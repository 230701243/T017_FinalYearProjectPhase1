package com.financeapp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.financeapp.dto.CategorizationResult;
import com.financeapp.dto.RecategorizeSummary;
import com.financeapp.ml.NaiveBayesClassifier;
import com.financeapp.model.Income;
import com.financeapp.model.MerchantCategoryMapping;
import com.financeapp.model.MlModelEvaluation;
import com.financeapp.model.Transaction;
import com.financeapp.model.UserCategoryRule;
import com.financeapp.repository.IncomeRepository;
import com.financeapp.repository.MerchantCategoryMappingRepository;
import com.financeapp.repository.MlModelEvaluationRepository;
import com.financeapp.repository.TransactionRepository;
import com.financeapp.repository.UserCategoryRuleRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class CategoryService {

    public static final int MIN_TRAINING_EXAMPLES = 5;
    public static final double ML_CONFIDENCE_THRESHOLD = 0.65;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public static final Set<String> STANDARD_CATEGORIES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "Food & Dining",
            "Utilities & Bills",
            "Shopping & Tech",
            "Transportation",
            "Entertainment",
            "Subscriptions",
            "Healthcare",
            "Insurance",
            "Investments",
            "Income & Salary",
            "Freelance & Business",
            "Uncategorized"
    )));

    public static final Set<String> EXPENSE_CATEGORIES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "Food & Dining",
            "Utilities & Bills",
            "Shopping & Tech",
            "Transportation",
            "Entertainment",
            "Subscriptions",
            "Healthcare",
            "Insurance",
            "Investments",
            "Uncategorized"
    )));

    public static final Set<String> INCOME_CATEGORIES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "Income & Salary",
            "Freelance & Business",
            "Investments",
            "Uncategorized"
    )));

    public static boolean isStandardCategory(String category) {
        if (category == null || category.trim().isEmpty()) {
            return false;
        }
        for (String std : STANDARD_CATEGORIES) {
            if (std.equalsIgnoreCase(category.trim())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isStandardExpenseCategory(String category) {
        if (category == null || category.trim().isEmpty()) {
            return false;
        }
        for (String std : EXPENSE_CATEGORIES) {
            if (std.equalsIgnoreCase(category.trim())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isStandardIncomeCategory(String category) {
        if (category == null || category.trim().isEmpty()) {
            return false;
        }
        for (String std : INCOME_CATEGORIES) {
            if (std.equalsIgnoreCase(category.trim())) {
                return true;
            }
        }
        return false;
    }

    public static String normalizeCategory(String category) {
        if (category == null || category.trim().isEmpty()) {
            return "Uncategorized";
        }
        for (String std : STANDARD_CATEGORIES) {
            if (std.equalsIgnoreCase(category.trim())) {
                return std;
            }
        }
        return "Uncategorized";
    }

    public static class CategoryRule {
        private final String category;
        private final List<String> keywords;

        public CategoryRule(String category, List<String> keywords) {
            this.category = category;
            this.keywords = Collections.unmodifiableList(keywords);
        }

        public String getCategory() { return category; }
        public List<String> getKeywords() { return keywords; }
    }

    private final List<CategoryRule> rules = new ArrayList<>();

    @Autowired(required = false)
    private TransactionRepository transactionRepository;

    @Autowired(required = false)
    private IncomeRepository incomeRepository;

    @Autowired(required = false)
    private UserCategoryRuleRepository userCategoryRuleRepository;

    @Autowired(required = false)
    private MerchantCategoryMappingRepository merchantCategoryMappingRepository;

    @Autowired(required = false)
    private MlModelEvaluationRepository mlModelEvaluationRepository;

    @Autowired(required = false)
    private PythonMlClientService pythonMlClientService;

    public CategoryService() {
        // Significantly expanded rule dictionary covering all standard categories, Indian merchants & financial descriptors

        // 1. Investments (covers investment, dividend, interest, savings, mutual funds, stocks, etc.)
        rules.add(new CategoryRule("Investments", Arrays.asList(
                "investment", "investments", "invest", "dividend", "interest", "stock", "stocks",
                "mutual fund", "sip", "shares", "equity", "etf", "crypto", "trading", "zerodha",
                "groww", "upstox", "savings", "saving", "deposit", "fd", "rd"
        )));

        // 2. Subscriptions (including streaming, gym, software, memberships)
        rules.add(new CategoryRule("Subscriptions", Arrays.asList(
                "subscription", "netflix", "spotify", "hotstar", "prime video", "prime", "disney",
                "youtube", "hulu", "apple music", "gym", "membership", "coursera", "icloud",
                "chatgpt", "patreon", "substack", "gaana", "wynk", "fitness"
        )));

        // 3. Entertainment (including movies, cinema, events, outings, friend expenses)
        rules.add(new CategoryRule("Entertainment", Arrays.asList(
                "movie", "cinema", "theatre", "pvr", "inox", "bookmyshow", "concert", "games",
                "gaming", "playstation", "steam", "event", "show", "bowling", "amusement", "fun",
                "cinepolis", "friend expenses", "friend", "friends", "outing", "party"
        )));

        // 4. Healthcare (including doctors, pharmacies, clinics, medical services)
        rules.add(new CategoryRule("Healthcare", Arrays.asList(
                "medical", "pharmacy", "doctor", "clinic", "hospital", "chemist", "medicine",
                "apollo", "1mg", "pharmeasy", "netmeds", "dental", "diagnostic", "lab", "care",
                "health", "dentist", "medplus",
                // Multilingual seed keywords: Hindi, Tamil, Malayalam, Kannada, Telugu, Bengali, Marathi
                "दवा", "दवाई", "अस्पताल", "इलाज", "डॉक्टर", "स्वास्थ्य",
                "மருந்து", "மருத்துவமனை", "மருத்துவர்", "சிகிச்சை",
                "മരുന്ന്", "ആശുപത്രി", "ഡോക്ടർ", "ചികിത്സ",
                "ಔಷಧ", "ಆಸ್ಪತ್ರೆ", "ವೈದ್ಯ", "ಚಿಕಿತ್ಸೆ",
                "మందులు", "ఆసుపత్రి", "వైద్యుడు", "చికిత్స",
                "ওষুধ", "হাসপাতাল", "ডাক্তার", "চিকিৎসা",
                "औषध", "दवाखाना", "रुग्णालय", "उपचार"
        )));

        // 5. Food & Dining
        rules.add(new CategoryRule("Food & Dining", Arrays.asList(
                "grocery", "supermarket", "food", "swiggy", "zomato", "dinner", "lunch", "breakfast",
                "mart", "restaurant", "cafe", "starbucks", "mcdonald", "kfc", "burger", "pizza",
                "domino", "blinkit", "zepto", "bigbasket", "instamart", "dunzo", "bakery", "subway",
                "eatfit", "kitchen", "sweet", "coffee", "snack",
                // Multilingual seed keywords: Hindi, Tamil, Malayalam, Kannada, Telugu, Bengali, Marathi
                "sabzi", "sabji", "सब्ज़ी", "सब्जी", "खाना", "राशन", "रोटी", "दूध", "फल", "चाय", "मिठाई",
                "காய்கறி", "உணவு", "சாப்பாடு", "மளிகை", "பால்", "பழம்", "தேநீர்",
                "പച്ചക്കറി", "ഭക്ഷണം", "പാല്", "അരി", "ചായ",
                "ತರಕಾರಿ", "ಊಟ", "ತಿಂಡಿ", "ಹಾಲು", "ಹಣ್ಣು", "ಕಾಫಿ",
                "కూరగాయలు", "ఆహారం", "భోజనం", "పాలు", "పండ్లు",
                "সবজি", "খাবার", "মাছ", "ভাত", "দুধ", "ফল", "চা",
                "भाजी", "जेवण", "दूध", "किराणा", "फळे", "चहा"
        )));

        // 6. Shopping & Tech
        rules.add(new CategoryRule("Shopping & Tech", Arrays.asList(
                "shopping", "amazon", "flipkart", "electronics", "cables", "tech", "gadget", "apple",
                "store", "laptop", "myntra", "ajio", "meesho", "clothing", "apparel", "shoes",
                "decathlon", "ikea", "mall", "retail", "fashion", "nykaa", "croma", "reliance digital",
                "purplle"
        )));

        // 7. Transportation
        rules.add(new CategoryRule("Transportation", Arrays.asList(
                "uber", "ola", "rapido", "fuel", "petrol", "diesel", "gas station", "flight", "train",
                "irctc", "cab", "taxi", "metro", "bus", "redbus", "fastag", "toll", "travel", "auto",
                "indigo", "air india", "spicejet", "parking",
                // Multilingual seed keywords: Hindi, Tamil, Malayalam, Kannada, Telugu, Bengali, Marathi
                "पेट्रोल", "डीज़ल", "किराया", "सवारी", "भाड़ा", "गाड़ी", "सफर",
                "பெட்ரோல்", "டீசல்", "பயணம்", "வண்டி", "பேருந்து", "ரயில்",
                "പെട്രോൾ", "ഡീസൽ", "യാത്ര", "വണ്ടി", "ബസ്",
                "ಪೆಟ್ರೋಲ್", "ಡೀಸೆಲ್", "ಪ್ರಯಾಣ", "ಬಸ್ಸು", "ರೈಲು",
                "పెట్రోల్", "డీజిల్", "ప్రయాణం", "బస్సు", "రైలు",
                "পেট্রোল", "ডিজেল", "ভাড়া", "গাড়ি", "বাস", "ট্রেন",
                "पेट्रोल", "डिझेल", "प्रवास", "भाडे", "गाडी"
        )));

        // 8. Utilities & Bills (including rent, EMI, utilities, phone/internet providers)
        rules.add(new CategoryRule("Utilities & Bills", Arrays.asList(
                "bill", "wifi", "electricity", "water", "utility", "utilities", "rent", "recharge",
                "mobile", "broadband", "internet", "dth", "bescom", "tatapower", "tneb", "lpg",
                "piped gas", "current", "eb bill", "maintenance", "jio", "airtel", "vi", "bsnl",
                "house", "housing", "cylinder", "emi", "loan",
                // Multilingual seed keywords: Hindi, Tamil, Malayalam, Kannada, Telugu, Bengali, Marathi
                "kiraya", "किराया", "बिजली", "पानी", "सिलेंडर", "गैस", "मकान", "ईएमआई", "कर्ज",
                "வாடகை", "மின்சாரம்", "தண்ணீர்", "சிலிண்டர்", "வீட்டு வாடகை", "கடன்",
                "വാടക", "വൈദ്യുതി", "വെള്ളം", "ഗ്യാസ്", "വാടകവീട്",
                "ಬಾಡಿಗೆ", "ವಿದ್ಯುತ್", "ನೀರು", "ಅನಿಲ", "ಸಾಲ",
                "అద్దె", "విద్యుత్", "నీరు", "గ్యాస్", "ఇంటి అద్దె", "రుణం",
                "ভাড়া", "বিদ্যুৎ", "জল", "গ্যাস", "বাড়ি ভাড়া",
                "भाडे", "वीज", "पाणी", "घरभाडे", "कर्ज"
        )));

        // 9. Insurance (including life, health, mediclaim, term, vehicle insurance & premiums)
        rules.add(new CategoryRule("Insurance", Arrays.asList(
                "insurance", "premium", "lic", "mediclaim", "health policy", "policy",
                "term insurance", "life insurance", "health insurance", "motor insurance",
                "car insurance", "bike insurance", "max bupa", "star health", "hdfc ergo",
                "icici lombard", "general insurance", "insure"
        )));

        // 10. Income & Salary (including salary, bonus, payout, refund, cashback, gift)
        rules.add(new CategoryRule("Income & Salary", Arrays.asList(
                "salary", "payroll", "bonus", "payout", "stipend", "wage", "refund",
                "cashback", "gift", "allowance"
        )));

        // 11. Freelance & Business
        rules.add(new CategoryRule("Freelance & Business", Arrays.asList(
                "freelance", "consulting", "contract", "invoice", "client", "upwork", "fiverr",
                "commission"
        )));
    }

    public List<CategoryRule> getRules() {
        return Collections.unmodifiableList(rules);
    }

    public CategorizationResult categorize(String description) {
        return categorize(description, null);
    }

    public CategorizationResult categorize(String description, String username) {
        return categorizeTransaction(description, null, null, null, null, null, username);
    }

    /**
     * 5-Tier Personalized Categorization Pipeline:
     * 1. Manual user selection (takes top priority)
     * 2. User-defined rules (user_category_rules)
     * 3. Previously learned merchant mappings (merchant_category_mappings)
     * 4. Built-in rule dictionary
     * 5. ML Prediction (Python multi-model service with Java Naive Bayes fallback);
     *    flags needsConfirmation=true whenever confidence < ML_CONFIDENCE_THRESHOLD (0.65).
     */
    public CategorizationResult categorizeTransaction(
            String description,
            String explicitMerchant,
            BigDecimal amount,
            LocalDateTime transactionDate,
            String explicitCategory,
            String transactionType,
            String username
    ) {
        String txType = transactionType != null ? transactionType.trim().toUpperCase(Locale.ROOT) : null;
        String merchantKey = extractAndNormalizeMerchant(description, explicitMerchant);
        String displayMerchant = (explicitMerchant != null && !explicitMerchant.isBlank())
                ? explicitMerchant.trim()
                : (!"unknown".equals(merchantKey) ? merchantKey : null);

        // Tier 1: Manual user selection takes priority
        if (explicitCategory != null && !explicitCategory.trim().isEmpty()
                && !"AUTO".equalsIgnoreCase(explicitCategory.trim())
                && !"Uncategorized".equalsIgnoreCase(explicitCategory.trim())) {
            String normalizedCat = normalizeCategory(explicitCategory);
            boolean validForType = txType == null
                    ? isStandardCategory(explicitCategory)
                    : ("INCOME".equals(txType) ? isStandardIncomeCategory(explicitCategory) : isStandardExpenseCategory(explicitCategory));
            if (validForType) {
                return new CategorizationResult(
                        normalizedCat,
                        "USER",
                        "USER",
                        1.0,
                        false,
                        null,
                        displayMerchant,
                        List.of(),
                        List.of(Map.of("feature", "manual_selection", "contribution", 1.0))
                );
            }
        }

        if (description == null || description.trim().isEmpty()) {
            return new CategorizationResult("Uncategorized", null, "UNASSIGNED", 0.0, true, null, displayMerchant, List.of(), List.of());
        }

        String normalized = description.toLowerCase(Locale.ROOT).trim();

        // Tier 2: User-defined custom rules
        if (username != null && userCategoryRuleRepository != null) {
            List<UserCategoryRule> userRules = userCategoryRuleRepository.findByUsernameAndActiveTrueOrderByPriorityAsc(username);
            for (UserCategoryRule rule : userRules) {
                if (!matchesTransactionType(rule.getTransactionType(), txType)) {
                    continue;
                }
                if (!matchesAmountRange(amount, rule.getMinAmount(), rule.getMaxAmount())) {
                    continue;
                }
                if (matchesUserRulePattern(normalized, merchantKey, rule)) {
                    return new CategorizationResult(
                            normalizeCategory(rule.getTargetCategory()),
                            "User Rule: " + rule.getRuleName(),
                            "USER_RULE",
                            1.0,
                            false,
                            null,
                            displayMerchant,
                            List.of(),
                            List.of(Map.of("feature", "user_rule:" + rule.getPattern(), "contribution", 1.0))
                    );
                }
            }
        }

        // Tier 3: Previously learned merchant mappings (remembered user corrections)
        if (username != null && merchantCategoryMappingRepository != null && !"unknown".equals(merchantKey)) {
            String lookupType = txType != null ? txType : "EXPENSE";
            Optional<MerchantCategoryMapping> mappingOpt = merchantCategoryMappingRepository
                    .findByUsernameAndNormalizedMerchantAndTransactionType(username, merchantKey, lookupType);
            if (mappingOpt.isPresent()) {
                MerchantCategoryMapping mapping = mappingOpt.get();
                double memConf = Math.min(0.99, 0.85 + 0.03 * mapping.getConfirmationCount());
                return new CategorizationResult(
                        normalizeCategory(mapping.getCategory()),
                        "Merchant Memory: " + mapping.getDisplayMerchant(),
                        "MERCHANT_MEMORY",
                        memConf,
                        false,
                        null,
                        mapping.getDisplayMerchant(),
                        List.of(),
                        List.of(Map.of("feature", "merchant_memory:" + mapping.getNormalizedMerchant(), "contribution", memConf))
                );
            }
        }

        // Tier 4: Built-in rule-based keyword dictionary
        for (CategoryRule rule : rules) {
            if (txType != null && !isCategoryAllowedForType(rule.getCategory(), txType)) {
                continue;
            }
            for (String keyword : rule.getKeywords()) {
                if (matchesKeyword(normalized, keyword)) {
                    return new CategorizationResult(
                            rule.getCategory(),
                            "Keyword: " + keyword,
                            "RULE",
                            0.92,
                            false,
                            null,
                            displayMerchant,
                            List.of(),
                            List.of(Map.of("feature", "keyword:" + keyword, "contribution", 0.92))
                    );
                }
            }
        }

        // Tier 5: ML Prediction (Python multi-model service first, Java Naive Bayes fallback)
        if (username != null) {
            List<Map<String, Object>> pyTraining = buildTrainingPayload(username, txType);

            if (pythonMlClientService != null) {
                Map<String, Object> reqBody = new LinkedHashMap<>();
                reqBody.put("username", username);
                reqBody.put("transaction_type", txType != null ? txType : "EXPENSE");
                reqBody.put("description", description);
                reqBody.put("merchant_name", displayMerchant);
                reqBody.put("amount", amount != null ? amount.doubleValue() : 0.0);
                reqBody.put("transaction_date", transactionDate != null ? transactionDate.toString() : LocalDateTime.now().toString());
                reqBody.put("previous_category", findPreviousCategory(username, txType));
                reqBody.put("user_category_history", computeUserCategoryHistory(username, txType));
                reqBody.put("training_examples", pyTraining);
                reqBody.put("preferred_model", "LogisticRegression");

                Optional<Map<String, Object>> mlOpt = pythonMlClientService.postJson("/api/ml/categorize/predict", reqBody);
                if (mlOpt.isPresent()) {
                    Map<String, Object> mlRes = mlOpt.get();
                    String predicted = String.valueOf(mlRes.getOrDefault("predicted_category", "Uncategorized"));
                    double conf = mlRes.get("confidence") instanceof Number n ? n.doubleValue() : 0.0;
                    boolean lowConf = Boolean.TRUE.equals(mlRes.get("needs_confirmation")) || conf < ML_CONFIDENCE_THRESHOLD;
                    String modelUsed = mlRes.get("model_used") != null ? String.valueOf(mlRes.get("model_used")) : "LogisticRegression";
                    String resolvedMerch = mlRes.get("merchant_name") != null ? String.valueOf(mlRes.get("merchant_name")) : displayMerchant;
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> alts = mlRes.get("top_alternatives") instanceof List<?> l
                            ? (List<Map<String, Object>>) l : List.of();
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> contribs = mlRes.get("feature_contributions") instanceof List<?> l
                            ? (List<Map<String, Object>>) l : List.of();

                    if (isCategoryAllowedForType(predicted, txType)) {
                        return new CategorizationResult(
                                normalizeCategory(predicted),
                                lowConf ? "Low-confidence ML (" + Math.round(conf * 100) + "%)" : "ML: " + modelUsed,
                                lowConf ? "ML_LOW_CONFIDENCE" : "ML",
                                conf,
                                lowConf,
                                modelUsed,
                                resolvedMerch,
                                alts,
                                contribs
                        );
                    }
                }
            }

            // Fallback: In-process Java Multinomial Naive Bayes (separated by transactionType)
            if (transactionRepository != null && incomeRepository != null) {
                List<NaiveBayesClassifier.TrainingExample> trainingData = buildJavaTrainingExamples(username, txType);
                if (trainingData.size() >= MIN_TRAINING_EXAMPLES) {
                    NaiveBayesClassifier classifier = new NaiveBayesClassifier();
                    classifier.train(trainingData);
                    NaiveBayesClassifier.PredictionResult pred = classifier.predictWithConfidence(description);
                    if (pred != null && isCategoryAllowedForType(pred.category(), txType)) {
                        double conf = pred.confidence();
                        boolean lowConf = conf < ML_CONFIDENCE_THRESHOLD;
                        return new CategorizationResult(
                                normalizeCategory(pred.category()),
                                lowConf ? "Low-confidence NaiveBayes (" + Math.round(conf * 100) + "%)" : "ML: JavaNaiveBayes",
                                lowConf ? "ML_LOW_CONFIDENCE" : "ML",
                                conf,
                                lowConf,
                                "JavaNaiveBayes",
                                displayMerchant,
                                List.of(),
                                List.of()
                        );
                    }
                }
            }
        }

        // Unassigned fallback (requires user confirmation)
        return new CategorizationResult("Uncategorized", null, "UNASSIGNED", 0.0, true, null, displayMerchant, List.of(), List.of());
    }

    /**
     * Remembers a user's manual category choice/correction for a merchant so future transactions match deterministically.
     */
    public void learnFromCorrection(String username, String description, String explicitMerchant, String category, String transactionType) {
        if (username == null || merchantCategoryMappingRepository == null || category == null) {
            return;
        }
        String normalizedCat = normalizeCategory(category);
        if ("Uncategorized".equalsIgnoreCase(normalizedCat)) {
            return;
        }
        String merchantKey = extractAndNormalizeMerchant(description, explicitMerchant);
        if ("unknown".equals(merchantKey)) {
            return;
        }
        String displayMerch = (explicitMerchant != null && !explicitMerchant.isBlank()) ? explicitMerchant.trim() : merchantKey;
        String txType = "INCOME".equalsIgnoreCase(transactionType) ? "INCOME" : "EXPENSE";

        MerchantCategoryMapping mapping = merchantCategoryMappingRepository
                .findByUsernameAndNormalizedMerchantAndTransactionType(username, merchantKey, txType)
                .orElseGet(MerchantCategoryMapping::new);

        mapping.setUsername(username);
        mapping.setNormalizedMerchant(merchantKey);
        mapping.setDisplayMerchant(displayMerch);
        mapping.setCategory(normalizedCat);
        mapping.setTransactionType(txType);
        mapping.setConfirmationCount(mapping.getId() == null ? 1 : mapping.getConfirmationCount() + 1);
        mapping.setLastUsedAt(LocalDateTime.now());
        merchantCategoryMappingRepository.save(mapping);
    }

    public String extractAndNormalizeMerchant(String description, String explicitMerchant) {
        if (explicitMerchant != null && !explicitMerchant.isBlank()) {
            return explicitMerchant.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        }
        if (description == null || description.isBlank()) {
            return "unknown";
        }
        String cleaned = description.trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\b(upi|imps|neft|rtgs|pos|card|tx|txn|ref|order|ord|id|paid to|payment to)\\b[:\\-#]*", " ")
                .replaceAll("[#\\-_/]*\\d+[a-z0-9\\-]*", " ")
                .replaceAll("[^\\p{L}\\p{M}\\p{N}\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.isEmpty()) {
            return "unknown";
        }
        String[] parts = cleaned.split("\\s+");
        if (parts.length == 1) {
            return parts[0];
        }
        return parts[0] + " " + parts[1];
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> evaluateCategorizationModels(String username, String transactionType) {
        String txType = "INCOME".equalsIgnoreCase(transactionType) ? "INCOME" : "EXPENSE";
        List<Map<String, Object>> trainingPayload = buildTrainingPayload(username, txType);

        if (pythonMlClientService != null) {
            Map<String, Object> req = new LinkedHashMap<>();
            req.put("transaction_type", txType);
            req.put("training_examples", trainingPayload);
            Optional<Map<String, Object>> evalOpt = pythonMlClientService.postJson("/api/ml/categorize/evaluate", req);
            if (evalOpt.isPresent()) {
                Map<String, Object> report = evalOpt.get();
                persistEvaluationRecords(username, txType, report);
                return report;
            }
        }

        // Honest fallback when Python ML service is offline: never fabricate metrics
        Map<String, Object> offline = new LinkedHashMap<>();
        offline.put("task_type", "CATEGORIZATION");
        offline.put("transaction_type", txType);
        offline.put("status", "ML_SERVICE_OFFLINE");
        offline.put("message", "Python ML service is offline. Start ml-service on port 8001 to run NaiveBayes, LogisticRegression, SVM, and RandomForest evaluations.");
        offline.put("models", List.of());
        return offline;
    }

    private void persistEvaluationRecords(String username, String txType, Map<String, Object> report) {
        if (mlModelEvaluationRepository == null) return;
        String datasetType = String.valueOf(report.getOrDefault("dataset_type", "SYNTHETIC_BENCHMARK"));
        int sampleCount = report.get("total_samples") instanceof Number n ? n.intValue() : 0;
        Object modelsObj = report.get("models");
        if (!(modelsObj instanceof List<?> modelList)) return;

        String fullJson;
        try {
            fullJson = OBJECT_MAPPER.writeValueAsString(report);
        } catch (Exception e) {
            fullJson = "{}";
        }

        for (Object item : modelList) {
            if (!(item instanceof Map<?, ?> m)) continue;
            MlModelEvaluation eval = new MlModelEvaluation();
            eval.setUsername(username);
            eval.setTaskType("CATEGORIZATION");
            eval.setTransactionType(txType);
            eval.setModelName(String.valueOf(m.get("model_name")));
            eval.setDatasetType(datasetType);
            eval.setSampleCount(sampleCount);
            eval.setAccuracy(m.get("accuracy") instanceof Number n ? n.doubleValue() : null);
            eval.setPrecisionMacro(m.get("precision_macro") instanceof Number n ? n.doubleValue() : null);
            eval.setRecallMacro(m.get("recall_macro") instanceof Number n ? n.doubleValue() : null);
            eval.setMacroF1(m.get("macro_f1") instanceof Number n ? n.doubleValue() : null);
            eval.setMetricsJson(fullJson);
            mlModelEvaluationRepository.save(eval);
        }
    }

    private boolean matchesTransactionType(String ruleType, String txType) {
        if (txType == null || ruleType == null || "BOTH".equalsIgnoreCase(ruleType)) return true;
        return ruleType.equalsIgnoreCase(txType);
    }

    private boolean matchesAmountRange(BigDecimal amount, BigDecimal minAmount, BigDecimal maxAmount) {
        if (amount == null) return minAmount == null && maxAmount == null;
        if (minAmount != null && amount.compareTo(minAmount) < 0) return false;
        if (maxAmount != null && amount.compareTo(maxAmount) > 0) return false;
        return true;
    }

    private boolean matchesUserRulePattern(String normalizedDesc, String merchantKey, UserCategoryRule rule) {
        String pattern = rule.getPattern() != null ? rule.getPattern().trim() : "";
        if (pattern.isEmpty()) return false;
        String lowerPat = pattern.toLowerCase(Locale.ROOT);
        String type = rule.getMatchType() != null ? rule.getMatchType().toUpperCase(Locale.ROOT) : "CONTAINS";
        return switch (type) {
            case "EXACT" -> normalizedDesc.equals(lowerPat) || merchantKey.equals(lowerPat);
            case "MERCHANT" -> merchantKey.contains(lowerPat) || normalizedDesc.contains(lowerPat);
            case "REGEX" -> {
                try {
                    yield Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(normalizedDesc).find();
                } catch (Exception e) {
                    yield false;
                }
            }
            default -> normalizedDesc.contains(lowerPat) || merchantKey.contains(lowerPat);
        };
    }

    private boolean isCategoryAllowedForType(String category, String txType) {
        if (category == null || "Uncategorized".equalsIgnoreCase(category.trim())) return false;
        if (txType == null) return isStandardCategory(category);
        if ("INCOME".equalsIgnoreCase(txType)) return isStandardIncomeCategory(category);
        return isStandardExpenseCategory(category);
    }

    private List<NaiveBayesClassifier.TrainingExample> buildJavaTrainingExamples(String username, String txType) {
        List<NaiveBayesClassifier.TrainingExample> out = new ArrayList<>();
        if ((txType == null || !"INCOME".equalsIgnoreCase(txType)) && transactionRepository != null) {
            for (Transaction t : transactionRepository.findByUsernameAndIsManuallyCategorizedTrue(username)) {
                if (isCategoryAllowedForType(t.getCategory(), "EXPENSE")) {
                    out.add(new NaiveBayesClassifier.TrainingExample(t.getDescription(), normalizeCategory(t.getCategory())));
                }
            }
        }
        if ((txType == null || "INCOME".equalsIgnoreCase(txType)) && incomeRepository != null) {
            for (Income i : incomeRepository.findByUsernameAndIsManuallyCategorizedTrue(username)) {
                if (isCategoryAllowedForType(i.getCategory(), "INCOME")) {
                    out.add(new NaiveBayesClassifier.TrainingExample(i.getDescription(), normalizeCategory(i.getCategory())));
                }
            }
        }
        return out;
    }

    private List<Map<String, Object>> buildTrainingPayload(String username, String txType) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!"INCOME".equalsIgnoreCase(txType) && transactionRepository != null) {
            for (Transaction t : transactionRepository.findByUsernameOrderByCreatedAtDesc(username)) {
                if ((t.isManuallyCategorized() || "USER_RULE".equals(t.getConfidenceSource()) || "MERCHANT_MEMORY".equals(t.getConfidenceSource()))
                        && isCategoryAllowedForType(t.getCategory(), "EXPENSE")) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("description", t.getDescription());
                    row.put("merchant_name", t.getMerchantName());
                    row.put("amount", t.getAmount() != null ? t.getAmount().doubleValue() : 0.0);
                    row.put("transaction_date", t.getCreatedAt() != null ? t.getCreatedAt().toString() : null);
                    row.put("category", normalizeCategory(t.getCategory()));
                    out.add(row);
                }
            }
        }
        if ("INCOME".equalsIgnoreCase(txType) && incomeRepository != null) {
            for (Income i : incomeRepository.findByUsernameOrderByCreatedAtDesc(username)) {
                if ((i.isManuallyCategorized() || "USER_RULE".equals(i.getConfidenceSource()) || "MERCHANT_MEMORY".equals(i.getConfidenceSource()))
                        && isCategoryAllowedForType(i.getCategory(), "INCOME")) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("description", i.getDescription());
                    row.put("merchant_name", i.getMerchantName());
                    row.put("amount", i.getAmount() != null ? i.getAmount().doubleValue() : 0.0);
                    row.put("transaction_date", i.getCreatedAt() != null ? i.getCreatedAt().toString() : null);
                    row.put("category", normalizeCategory(i.getCategory()));
                    out.add(row);
                }
            }
        }
        return out;
    }

    private String findPreviousCategory(String username, String txType) {
        if ("INCOME".equalsIgnoreCase(txType) && incomeRepository != null) {
            List<Income> list = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
            return list.isEmpty() ? null : list.get(0).getCategory();
        }
        if (transactionRepository != null) {
            List<Transaction> list = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
            return list.isEmpty() ? null : list.get(0).getCategory();
        }
        return null;
    }

    private Map<String, Double> computeUserCategoryHistory(String username, String txType) {
        Map<String, Integer> counts = new HashMap<>();
        int total = 0;
        if (!"INCOME".equalsIgnoreCase(txType) && transactionRepository != null) {
            for (Transaction t : transactionRepository.findByUsernameOrderByCreatedAtDesc(username)) {
                if (isCategoryAllowedForType(t.getCategory(), "EXPENSE")) {
                    counts.merge(normalizeCategory(t.getCategory()), 1, Integer::sum);
                    total++;
                }
            }
        } else if ("INCOME".equalsIgnoreCase(txType) && incomeRepository != null) {
            for (Income i : incomeRepository.findByUsernameOrderByCreatedAtDesc(username)) {
                if (isCategoryAllowedForType(i.getCategory(), "INCOME")) {
                    counts.merge(normalizeCategory(i.getCategory()), 1, Integer::sum);
                    total++;
                }
            }
        }
        if (total == 0) return Map.of();
        Map<String, Double> priors = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            priors.put(e.getKey(), (double) e.getValue() / total);
        }
        return priors;
    }

    private boolean matchesKeyword(String text, String keyword) {
        if (keyword == null || keyword.isEmpty() || text == null || text.isEmpty()) return false;
        String k = keyword.toLowerCase(Locale.ROOT).trim();
        String t = text.toLowerCase(Locale.ROOT).trim();

        // Direct containment
        if (k.contains(" ") || k.contains("-")) {
            return t.contains(k);
        }

        // Unicode-aware word boundary pattern
        String regex = "(?i)(?U)(?:^|[^\\p{L}\\p{M}\\p{N}])" + Pattern.quote(k) + "(?:$|[^\\p{L}\\p{M}\\p{N}])";
        if (Pattern.compile(regex).matcher(t).find()) {
            return true;
        }
        return t.equals(k);
    }

    /**
     * Retroactively recategorizes all currently Uncategorized transactions for the given user.
     * Manual overrides are preserved.
     */
    public RecategorizeSummary recategorizeUncategorized(String username) {
        if (transactionRepository == null) {
            return new RecategorizeSummary(0, 0, 0, List.of(), List.of());
        }

        List<Transaction> transactions = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<RecategorizeSummary.RecategorizeDetail> matched = new ArrayList<>();
        List<RecategorizeSummary.RecategorizeDetail> unmatched = new ArrayList<>();

        int totalUncategorized = 0;

        for (Transaction t : transactions) {
            // Only process currently Uncategorized and not manually overridden
            if (!t.isManuallyCategorized() && (t.getCategory() == null || "Uncategorized".equalsIgnoreCase(t.getCategory()))) {
                totalUncategorized++;
                CategorizationResult result = categorizeTransaction(
                        t.getDescription(), t.getMerchantName(), t.getAmount(), t.getCreatedAt(), null, "EXPENSE", username);

                if (result != null && !"Uncategorized".equalsIgnoreCase(result.category())) {
                    String prevCategory = t.getCategory();
                    t.setCategory(result.category());
                    t.setMatchedRule(result.matchedRule());
                    t.setConfidenceSource(result.confidenceSource());
                    t.setPredictionConfidence(result.confidence());
                    t.setNeedsConfirmation(result.needsConfirmation());
                    t.setMlModelUsed(result.mlModelUsed());
                    if (t.getMerchantName() == null && result.merchantName() != null) {
                        t.setMerchantName(result.merchantName());
                    }
                    transactionRepository.save(t);

                    matched.add(new RecategorizeSummary.RecategorizeDetail(
                            t.getId(),
                            t.getDescription(),
                            prevCategory,
                            result.category(),
                            result.matchedRule(),
                            result.confidenceSource()
                    ));
                } else {
                    unmatched.add(new RecategorizeSummary.RecategorizeDetail(
                            t.getId(),
                            t.getDescription(),
                            "Uncategorized",
                            "Uncategorized",
                            null,
                            "UNASSIGNED"
                    ));
                }
            }
        }

        // Also process Uncategorized Incomes for this user
        if (incomeRepository != null) {
            List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
            for (Income i : incomes) {
                if (!i.isManuallyCategorized() && (i.getCategory() == null || "Uncategorized".equalsIgnoreCase(i.getCategory()))) {
                    totalUncategorized++;
                    CategorizationResult result = categorizeTransaction(
                            i.getDescription(), i.getMerchantName(), i.getAmount(), i.getCreatedAt(), null, "INCOME", username);
                    if (result != null && !"Uncategorized".equalsIgnoreCase(result.category())) {
                        String prevCategory = i.getCategory();
                        i.setCategory(result.category());
                        i.setMatchedRule(result.matchedRule());
                        i.setConfidenceSource(result.confidenceSource());
                        i.setPredictionConfidence(result.confidence());
                        i.setNeedsConfirmation(result.needsConfirmation());
                        i.setMlModelUsed(result.mlModelUsed());
                        if (i.getMerchantName() == null && result.merchantName() != null) {
                            i.setMerchantName(result.merchantName());
                        }
                        incomeRepository.save(i);

                        matched.add(new RecategorizeSummary.RecategorizeDetail(
                                i.getId(),
                                i.getDescription(),
                                prevCategory,
                                result.category(),
                                result.matchedRule(),
                                result.confidenceSource()
                        ));
                    } else {
                        unmatched.add(new RecategorizeSummary.RecategorizeDetail(
                                i.getId(),
                                i.getDescription(),
                                "Uncategorized",
                                "Uncategorized",
                                null,
                                "UNASSIGNED"
                        ));
                    }
                }
            }
        }

        return new RecategorizeSummary(totalUncategorized, matched.size(), unmatched.size(), matched, unmatched);
    }

    /**
     * Retroactively recategorizes all currently Uncategorized transactions across EVERY user.
     */
    public RecategorizeSummary recategorizeAllUsersUncategorized() {
        if (transactionRepository == null) {
            return new RecategorizeSummary(0, 0, 0, List.of(), List.of());
        }

        List<Transaction> transactions = transactionRepository.findAll();
        List<RecategorizeSummary.RecategorizeDetail> matched = new ArrayList<>();
        List<RecategorizeSummary.RecategorizeDetail> unmatched = new ArrayList<>();

        int totalUncategorized = 0;

        for (Transaction t : transactions) {
            if (!t.isManuallyCategorized() && (t.getCategory() == null || "Uncategorized".equalsIgnoreCase(t.getCategory()))) {
                totalUncategorized++;
                CategorizationResult result = categorize(t.getDescription(), t.getUsername());

                if (result != null && !"Uncategorized".equalsIgnoreCase(result.category())) {
                    String prevCategory = t.getCategory();
                    t.setCategory(result.category());
                    t.setMatchedRule(result.matchedRule());
                    t.setConfidenceSource(result.confidenceSource());
                    transactionRepository.save(t);

                    matched.add(new RecategorizeSummary.RecategorizeDetail(
                            t.getId(),
                            t.getDescription(),
                            prevCategory,
                            result.category(),
                            result.matchedRule(),
                            result.confidenceSource()
                    ));
                } else {
                    unmatched.add(new RecategorizeSummary.RecategorizeDetail(
                            t.getId(),
                            t.getDescription(),
                            "Uncategorized",
                            "Uncategorized",
                            null,
                            "UNASSIGNED"
                    ));
                }
            }
        }

        if (incomeRepository != null) {
            List<Income> incomes = incomeRepository.findAll();
            for (Income i : incomes) {
                if (!i.isManuallyCategorized() && (i.getCategory() == null || "Uncategorized".equalsIgnoreCase(i.getCategory()))) {
                    totalUncategorized++;
                    CategorizationResult result = categorize(i.getDescription(), i.getUsername());
                    if (result != null && !"Uncategorized".equalsIgnoreCase(result.category())) {
                        String prevCategory = i.getCategory();
                        i.setCategory(result.category());
                        i.setMatchedRule(result.matchedRule());
                        i.setConfidenceSource(result.confidenceSource());
                        incomeRepository.save(i);

                        matched.add(new RecategorizeSummary.RecategorizeDetail(
                                i.getId(),
                                i.getDescription(),
                                prevCategory,
                                result.category(),
                                result.matchedRule(),
                                result.confidenceSource()
                        ));
                    } else {
                        unmatched.add(new RecategorizeSummary.RecategorizeDetail(
                                i.getId(),
                                i.getDescription(),
                                "Uncategorized",
                                "Uncategorized",
                                null,
                                "UNASSIGNED"
                        ));
                    }
                }
            }
        }

        return new RecategorizeSummary(totalUncategorized, matched.size(), unmatched.size(), matched, unmatched);
    }

    /**
     * Sanitizes any non-standard categories (e.g. "family", "piggybank") in existing transactions.
     * If the transaction description matches a standard rule, it is categorized properly;
     * otherwise it defaults to "Uncategorized".
     */
    public List<Transaction> sanitizeNonStandardCategories(String username) {
        if (transactionRepository == null) {
            return List.of();
        }

        List<Transaction> transactions = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Transaction> updated = new ArrayList<>();

        for (Transaction t : transactions) {
            if (t.getCategory() != null && !isStandardCategory(t.getCategory())) {
                CategorizationResult result = categorize(t.getDescription(), username);
                if (!"Uncategorized".equalsIgnoreCase(result.category())) {
                    t.setCategory(result.category());
                    t.setMatchedRule(result.matchedRule());
                    t.setConfidenceSource(result.confidenceSource());
                } else {
                    t.setCategory("Uncategorized");
                    t.setMatchedRule(null);
                    t.setConfidenceSource("UNASSIGNED");
                }
                t.setManuallyCategorized(false);
                transactionRepository.save(t);
                updated.add(t);
            }
        }

        return updated;
    }
}
