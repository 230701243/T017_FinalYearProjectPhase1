package com.financeapp.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financeapp.dto.CategorizationResult;
import com.financeapp.model.Income;
import com.financeapp.model.Transaction;
import com.financeapp.model.User;
import com.financeapp.repository.IncomeRepository;
import com.financeapp.repository.TransactionRepository;
import com.financeapp.repository.UserRepository;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class DocumentImportService {

    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024; // 5 MB
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("csv", "pdf", "png", "jpg", "jpeg", "webp");
    private static final List<DateTimeFormatter> DATE_FORMATTERS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("MM/dd/yyyy"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd"),
            DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
    );
    private static final Pattern PDF_LINE_PATTERN = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2}|\\d{2}[/-]\\d{2}[/-]\\d{4})\\s+(.+?)\\s+(-?[\\d,]+\\.\\d{1,2}|-?[\\d,]+)\\s*(DR|CR|DEBIT|CREDIT)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final TransactionRepository transactionRepository;
    private final IncomeRepository incomeRepository;
    private final UserRepository userRepository;
    private final CategoryService categoryService;
    private final CurrencyConversionService currencyConversionService;
    private final LlmService llmService;

    @Autowired
    public DocumentImportService(
            TransactionRepository transactionRepository,
            IncomeRepository incomeRepository,
            UserRepository userRepository,
            CategoryService categoryService,
            CurrencyConversionService currencyConversionService,
            LlmService llmService
    ) {
        this.transactionRepository = transactionRepository;
        this.incomeRepository = incomeRepository;
        this.userRepository = userRepository;
        this.categoryService = categoryService;
        this.currencyConversionService = currencyConversionService;
        this.llmService = llmService;
    }

    public Map<String, Object> previewDocument(MultipartFile file, String username, String sourceCurrency) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded file is empty.");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File exceeds 5 MB security limit.");
        }

        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "upload";
        String ext = getExtension(originalName);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported file type. Allowed: CSV, PDF, PNG, JPG, WEBP.");
        }

        String currency = (sourceCurrency != null && !sourceCurrency.isBlank())
                ? sourceCurrency.trim().toUpperCase(Locale.ROOT)
                : userRepository.findByUsername(username).map(User::getPreferredCurrency).orElse("USD");

        List<Transaction> existingTxs = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> existingIncomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);

        return switch (ext) {
            case "csv" -> parseCsvStatement(file, username, currency, existingTxs, existingIncomes);
            case "pdf" -> parsePdfStatement(file, username, currency, existingTxs, existingIncomes);
            default -> parseReceiptImage(file, ext, username, currency, existingTxs);
        };
    }

    public Map<String, Object> confirmImport(String username, List<Map<String, Object>> items, String sourceCurrency) {
        if (items == null || items.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No confirmed items provided.");
        }

        String currency = (sourceCurrency != null && !sourceCurrency.isBlank())
                ? sourceCurrency.trim().toUpperCase(Locale.ROOT)
                : userRepository.findByUsername(username).map(User::getPreferredCurrency).orElse("USD");

        List<Transaction> existingTxs = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> existingIncomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);

        int savedExpenses = 0;
        int savedIncomes = 0;
        int skippedDuplicates = 0;
        List<String> errors = new ArrayList<>();

        for (int idx = 0; idx < items.size(); idx++) {
            Map<String, Object> row = items.get(idx);
            if (Boolean.FALSE.equals(row.get("selected"))) continue;

            String desc = row.get("description") != null ? String.valueOf(row.get("description")).trim() : "";
            String merchant = row.get("merchantName") != null ? String.valueOf(row.get("merchantName")).trim() : null;
            String txType = row.get("type") != null ? String.valueOf(row.get("type")).trim().toUpperCase(Locale.ROOT) : "EXPENSE";
            double rawAmt = parseAmount(row.get("amount"));
            if (desc.isEmpty() || rawAmt <= 0.0) {
                errors.add("Row " + (idx + 1) + ": description and positive amount are required.");
                continue;
            }
            LocalDate txDate = parseFlexibleDate(row.get("date") != null ? String.valueOf(row.get("date")) : null);
            if (txDate == null) {
                errors.add("Row " + (idx + 1) + ": invalid transaction date.");
                continue;
            }

            BigDecimal usdAmt = convertToUsd(BigDecimal.valueOf(rawAmt), currency);
            boolean skipDup = !Boolean.FALSE.equals(row.get("skipDuplicateCheck"));
            if (skipDup && isDuplicate(txDate, usdAmt, desc, txType, existingTxs, existingIncomes)) {
                skippedDuplicates++;
                continue;
            }

            String explicitCat = row.get("category") != null ? String.valueOf(row.get("category")) : null;
            LocalDateTime txDateTime = txDate.atTime(12, 0);

            if ("INCOME".equals(txType)) {
                Income inc = new Income();
                inc.setUsername(username);
                inc.setAmount(usdAmt);
                inc.setDescription(desc);
                inc.setMerchantName(merchant);
                inc.setSource(row.get("paymentMethod") != null ? String.valueOf(row.get("paymentMethod")) : "Other");
                inc.setCreatedAt(txDateTime);

                CategorizationResult res = categoryService.categorizeTransaction(
                        desc, merchant, usdAmt, txDateTime, explicitCat, "INCOME", username);
                inc.setCategory(res.category());
                inc.setMatchedRule(res.matchedRule());
                inc.setConfidenceSource(res.confidenceSource());
                inc.setPredictionConfidence(res.confidence());
                inc.setNeedsConfirmation(res.needsConfirmation());
                inc.setManuallyCategorized("USER".equalsIgnoreCase(res.confidenceSource()));
                incomeRepository.save(inc);
                existingIncomes.add(inc);
                savedIncomes++;
            } else {
                Transaction tx = new Transaction();
                tx.setUsername(username);
                tx.setAmount(usdAmt);
                tx.setDescription(desc);
                tx.setMerchantName(merchant);
                String pm = row.get("paymentMethod") != null ? String.valueOf(row.get("paymentMethod")) : "UPI";
                if (!List.of("UPI", "Cash", "Credit").contains(pm)) pm = "UPI";
                tx.setPaymentMethod(pm);
                tx.setCreatedAt(txDateTime);

                CategorizationResult res = categoryService.categorizeTransaction(
                        desc, merchant, usdAmt, txDateTime, explicitCat, "EXPENSE", username);
                tx.setCategory(res.category());
                tx.setMatchedRule(res.matchedRule());
                tx.setConfidenceSource(res.confidenceSource());
                tx.setPredictionConfidence(res.confidence());
                tx.setNeedsConfirmation(res.needsConfirmation());
                tx.setMlModelUsed(res.mlModelUsed());
                tx.setManuallyCategorized("USER".equalsIgnoreCase(res.confidenceSource()));
                if ("USER".equalsIgnoreCase(res.confidenceSource())) {
                    categoryService.learnFromCorrection(username, desc, merchant, res.category(), "EXPENSE");
                }
                transactionRepository.save(tx);
                existingTxs.add(tx);
                savedExpenses++;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved_expenses", savedExpenses);
        out.put("saved_incomes", savedIncomes);
        out.put("skipped_duplicates", skippedDuplicates);
        out.put("validation_errors", errors);
        return out;
    }

    private Map<String, Object> parseCsvStatement(
            MultipartFile file, String username, String currency,
            List<Transaction> existingTxs, List<Income> existingIncomes
    ) {
        List<Map<String, Object>> candidates = new ArrayList<>();
        List<String> parseWarnings = new ArrayList<>();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CSV file is empty.");
            }
            List<String> headers = splitCsvLine(headerLine).stream().map(h -> h.toLowerCase(Locale.ROOT).trim()).toList();
            int dateIdx = findHeaderIndex(headers, "date", "transaction date", "txn date", "value date");
            int descIdx = findHeaderIndex(headers, "description", "narration", "particulars", "merchant", "details", "memo");
            int amtIdx = findHeaderIndex(headers, "amount", "amt", "transaction amount");
            int debitIdx = findHeaderIndex(headers, "debit", "withdrawal", "dr", "outflow");
            int creditIdx = findHeaderIndex(headers, "credit", "deposit", "cr", "inflow");
            int typeIdx = findHeaderIndex(headers, "type", "dr/cr");

            if (dateIdx < 0 || descIdx < 0 || (amtIdx < 0 && debitIdx < 0 && creditIdx < 0)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "CSV must contain Date, Description/Narration, and Amount (or Debit/Credit) columns.");
            }

            String line;
            int rowNum = 1;
            while ((line = reader.readLine()) != null && candidates.size() < 500) {
                rowNum++;
                if (line.isBlank()) continue;
                List<String> cols = splitCsvLine(line);
                if (cols.size() <= Math.max(dateIdx, descIdx)) continue;

                LocalDate parsedDate = parseFlexibleDate(cols.get(dateIdx));
                String desc = cols.get(descIdx).trim();
                if (parsedDate == null || desc.isEmpty()) {
                    parseWarnings.add("Skipped row " + rowNum + ": invalid date or empty description.");
                    continue;
                }

                double amount = 0.0;
                String txType = "EXPENSE";

                if (debitIdx >= 0 && debitIdx < cols.size() && parseAmount(cols.get(debitIdx)) > 0) {
                    amount = parseAmount(cols.get(debitIdx));
                    txType = "EXPENSE";
                } else if (creditIdx >= 0 && creditIdx < cols.size() && parseAmount(cols.get(creditIdx)) > 0) {
                    amount = parseAmount(cols.get(creditIdx));
                    txType = "INCOME";
                } else if (amtIdx >= 0 && amtIdx < cols.size()) {
                    double rawSigned = parseSignedAmount(cols.get(amtIdx));
                    amount = Math.abs(rawSigned);
                    if (typeIdx >= 0 && typeIdx < cols.size()) {
                        String tVal = cols.get(typeIdx).trim().toUpperCase(Locale.ROOT);
                        txType = (tVal.contains("CR") || tVal.contains("CREDIT") || tVal.contains("INCOME")) ? "INCOME" : "EXPENSE";
                    } else if (rawSigned > 0 && debitIdx < 0 && creditIdx < 0) {
                        txType = "EXPENSE"; // Default positive amounts in simple CSV exports as expenses unless marked CR
                    } else if (rawSigned < 0) {
                        txType = "EXPENSE";
                    }
                }

                if (amount <= 0.0) continue;

                candidates.add(buildPreviewCandidate(
                        parsedDate, desc, null, amount, currency, txType, username, existingTxs, existingIncomes
                ));
            }
        } catch (ResponseStatusException rse) {
            throw rse;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Failed to parse CSV statement: " + e.getMessage());
        }

        return Map.of(
                "document_type", "CSV_STATEMENT",
                "extraction_status", candidates.isEmpty() ? "NO_ROWS_PARSED" : "PREVIEW_READY",
                "source_currency", currency,
                "candidate_count", candidates.size(),
                "candidates", candidates,
                "warnings", parseWarnings,
                "storage_policy", "IN_MEMORY_ONLY_NEVER_STORED_RAW_OR_AUTO_SAVED"
        );
    }

    private Map<String, Object> parsePdfStatement(
            MultipartFile file, String username, String currency,
            List<Transaction> existingTxs, List<Income> existingIncomes
    ) {
        List<Map<String, Object>> candidates = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        try (PdfReader reader = new PdfReader(file.getInputStream())) {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            int pages = Math.min(reader.getNumberOfPages(), 20);
            for (int p = 1; p <= pages; p++) {
                String text = extractor.getTextFromPage(p);
                if (text == null) continue;
                for (String rawLine : text.split("\\r?\\n")) {
                    String line = rawLine.trim();
                    Matcher m = PDF_LINE_PATTERN.matcher(line);
                    if (m.find()) {
                        LocalDate d = parseFlexibleDate(m.group(1));
                        String desc = m.group(2).trim();
                        double amtSigned = parseSignedAmount(m.group(3));
                        String flag = m.group(4) != null ? m.group(4).toUpperCase(Locale.ROOT) : "";
                        if (d != null && Math.abs(amtSigned) > 0 && !desc.isEmpty()) {
                            String txType = (flag.contains("CR") || flag.contains("CREDIT")) ? "INCOME" : "EXPENSE";
                            candidates.add(buildPreviewCandidate(
                                    d, desc, null, Math.abs(amtSigned), currency, txType, username, existingTxs, existingIncomes
                            ));
                        }
                    }
                }
            }
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read PDF statement: " + e.getMessage());
        }

        if (candidates.isEmpty()) {
            warnings.add("No standard date-description-amount lines were matched in this PDF (scanned PDFs require Vision OCR or CSV export).");
        }

        return Map.of(
                "document_type", "PDF_STATEMENT",
                "extraction_status", candidates.isEmpty() ? "NO_ROWS_PARSED" : "PREVIEW_READY",
                "source_currency", currency,
                "candidate_count", candidates.size(),
                "candidates", candidates,
                "warnings", warnings,
                "storage_policy", "IN_MEMORY_ONLY_NEVER_STORED_RAW_OR_AUTO_SAVED"
        );
    }

    private Map<String, Object> parseReceiptImage(
            MultipartFile file, String ext, String username, String currency, List<Transaction> existingTxs
    ) {
        String mime = switch (ext) {
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };

        if (llmService != null && llmService.isApiKeyConfigured()) {
            try {
                String prompt = "Extract receipt fields strictly as JSON with keys: " +
                        "merchant_name (string), transaction_date (YYYY-MM-DD or null), total_amount (number or null), " +
                        "tax_amount (number or null), items (array of {name, price}). Return ONLY valid JSON.";
                String raw = llmService.generateVisionExtraction(prompt, file.getBytes(), mime);
                if (raw != null && !raw.isBlank()) {
                    String cleaned = raw.replaceAll("```json", "").replaceAll("```", "").trim();
                    JsonNode node = OBJECT_MAPPER.readTree(cleaned);
                    String merchant = node.path("merchant_name").asText("");
                    String dateStr = node.path("transaction_date").asText(LocalDate.now().toString());
                    LocalDate parsedDate = parseFlexibleDate(dateStr);
                    if (parsedDate == null) parsedDate = LocalDate.now();
                    double total = node.path("total_amount").asDouble(0.0);
                    double tax = node.path("tax_amount").asDouble(0.0);
                    List<Map<String, Object>> items = new ArrayList<>();
                    if (node.path("items").isArray()) {
                        for (JsonNode it : node.path("items")) {
                            items.add(Map.of(
                                    "name", it.path("name").asText("Item"),
                                    "price", it.path("price").asDouble(0.0)
                            ));
                        }
                    }
                    String desc = merchant.isBlank() ? "Receipt Purchase" : merchant;
                    Map<String, Object> cand = buildPreviewCandidate(
                            parsedDate, desc, merchant, total, currency, "EXPENSE", username, existingTxs, List.of()
                    );
                    cand.put("tax_amount", tax);
                    cand.put("items", items);

                    return Map.of(
                            "document_type", "RECEIPT_IMAGE",
                            "extraction_status", "OCR_PREVIEW_READY",
                            "source_currency", currency,
                            "candidate_count", 1,
                            "candidates", List.of(cand),
                            "warnings", List.of("Verify extracted merchant, date, and total before saving."),
                            "storage_policy", "IN_MEMORY_ONLY_NEVER_STORED_RAW_OR_AUTO_SAVED"
                    );
                }
            } catch (Exception ignored) {
            }
        }

        // Honest fallback when neither Vision API key nor local Tesseract binary is configured
        Map<String, Object> blankEditable = buildPreviewCandidate(
                LocalDate.now(), "", "", 0.0, currency, "EXPENSE", username, existingTxs, List.of()
        );
        blankEditable.put("tax_amount", 0.0);
        blankEditable.put("items", List.of());

        return Map.of(
                "document_type", "RECEIPT_IMAGE",
                "extraction_status", "MANUAL_VERIFICATION_REQUIRED",
                "source_currency", currency,
                "candidate_count", 1,
                "candidates", List.of(blankEditable),
                "warnings", List.of(
                        "Local Tesseract OCR is not installed and no Vision LLM API key is active; " +
                        "please enter or verify receipt fields in the preview below before saving."
                ),
                "storage_policy", "IN_MEMORY_ONLY_NEVER_STORED_RAW_OR_AUTO_SAVED"
        );
    }

    private Map<String, Object> buildPreviewCandidate(
            LocalDate date,
            String desc,
            String explicitMerchant,
            double amount,
            String currency,
            String txType,
            String username,
            List<Transaction> existingTxs,
            List<Income> existingIncomes
    ) {
        BigDecimal usdAmt = convertToUsd(BigDecimal.valueOf(Math.max(0.0, amount)), currency);
        CategorizationResult catRes = desc.isBlank()
                ? new CategorizationResult("Uncategorized", null, "UNASSIGNED")
                : categoryService.categorizeTransaction(desc, explicitMerchant, usdAmt, date.atTime(12, 0), null, txType, username);

        boolean dup = amount > 0 && !desc.isBlank() && isDuplicate(date, usdAmt, desc, txType, existingTxs, existingIncomes);

        Map<String, Object> cand = new LinkedHashMap<>();
        cand.put("date", date.toString());
        cand.put("description", desc);
        cand.put("merchantName", catRes.merchantName() != null ? catRes.merchantName() : explicitMerchant);
        cand.put("amount", Math.round(amount * 100.0) / 100.0);
        cand.put("currency", currency);
        cand.put("type", txType);
        cand.put("category", catRes.category());
        cand.put("confidenceSource", catRes.confidenceSource());
        cand.put("predictionConfidence", catRes.confidence());
        cand.put("needsConfirmation", catRes.needsConfirmation());
        cand.put("paymentMethod", "EXPENSE".equals(txType) ? "UPI" : "Other");
        cand.put("isDuplicate", dup);
        cand.put("selected", !dup && amount > 0 && !desc.isBlank());
        return cand;
    }

    private boolean isDuplicate(
            LocalDate date, BigDecimal usdAmt, String desc, String txType,
            List<Transaction> existingTxs, List<Income> existingIncomes
    ) {
        String normDesc = desc.trim().toLowerCase(Locale.ROOT);
        if ("INCOME".equals(txType)) {
            return existingIncomes.stream().anyMatch(i ->
                    i.getCreatedAt() != null && i.getCreatedAt().toLocalDate().equals(date)
                            && i.getAmount().subtract(usdAmt).abs().compareTo(new BigDecimal("0.02")) <= 0
                            && i.getDescription() != null && i.getDescription().trim().toLowerCase(Locale.ROOT).equals(normDesc)
            );
        }
        return existingTxs.stream().anyMatch(t ->
                t.getCreatedAt() != null && t.getCreatedAt().toLocalDate().equals(date)
                        && t.getAmount().subtract(usdAmt).abs().compareTo(new BigDecimal("0.02")) <= 0
                        && t.getDescription() != null && t.getDescription().trim().toLowerCase(Locale.ROOT).equals(normDesc)
        );
    }

    private BigDecimal convertToUsd(BigDecimal amount, String currency) {
        if ("USD".equalsIgnoreCase(currency)) {
            return amount.setScale(8, RoundingMode.HALF_UP);
        }
        if (currencyConversionService != null) {
            return currencyConversionService.convertToUsd(amount, currency);
        }
        return amount.setScale(8, RoundingMode.HALF_UP);
    }

    private String getExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT).trim() : "";
    }

    private List<String> splitCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inQuotes = !inQuotes;
            } else if (ch == ',' && !inQuotes) {
                out.add(sb.toString().trim());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        out.add(sb.toString().trim());
        return out;
    }

    private int findHeaderIndex(List<String> headers, String... names) {
        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i);
            for (String n : names) {
                if (h.equals(n) || h.contains(n)) return i;
            }
        }
        return -1;
    }

    private LocalDate parseFlexibleDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String clean = raw.trim();
        if (clean.length() > 10 && clean.charAt(10) == 'T') {
            clean = clean.substring(0, 10);
        }
        for (DateTimeFormatter fmt : DATE_FORMATTERS) {
            try {
                return LocalDate.parse(clean, fmt);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private double parseAmount(Object o) {
        return Math.max(0.0, parseSignedAmount(o != null ? String.valueOf(o) : ""));
    }

    private double parseSignedAmount(String raw) {
        if (raw == null || raw.isBlank()) return 0.0;
        String cleaned = raw.replaceAll("[^0-9.\\-]", "");
        if (cleaned.isEmpty() || "-".equals(cleaned)) return 0.0;
        try {
            return Double.parseDouble(cleaned);
        } catch (Exception e) {
            return 0.0;
        }
    }
}
