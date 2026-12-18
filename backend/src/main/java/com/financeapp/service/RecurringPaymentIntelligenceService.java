package com.financeapp.service;

import com.financeapp.model.DismissedRecurringPattern;
import com.financeapp.model.Subscription;
import com.financeapp.model.Transaction;
import com.financeapp.repository.DismissedRecurringPatternRepository;
import com.financeapp.repository.SubscriptionRepository;
import com.financeapp.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class RecurringPaymentIntelligenceService {

    private final TransactionRepository transactionRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final DismissedRecurringPatternRepository dismissedRepository;
    private final CategoryService categoryService;

    @Autowired
    public RecurringPaymentIntelligenceService(
            TransactionRepository transactionRepository,
            SubscriptionRepository subscriptionRepository,
            DismissedRecurringPatternRepository dismissedRepository,
            CategoryService categoryService
    ) {
        this.transactionRepository = transactionRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.dismissedRepository = dismissedRepository;
        this.categoryService = categoryService;
    }

    public Map<String, Object> analyzeRecurringPayments(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Subscription> activeSubs = subscriptionRepository.findByUsernameAndIsActiveTrue(username);
        Set<String> dismissedMerchants = dismissedRepository.findByUsername(username).stream()
                .map(DismissedRecurringPattern::getNormalizedMerchant)
                .collect(Collectors.toSet());

        Set<String> confirmedSubNames = activeSubs.stream()
                .map(s -> categoryService.extractAndNormalizeMerchant(s.getName(), null))
                .collect(Collectors.toSet());

        // Group historical transactions by normalized merchant
        Map<String, List<Transaction>> byMerchant = new LinkedHashMap<>();
        for (Transaction t : expenses) {
            String key = categoryService.extractAndNormalizeMerchant(t.getDescription(), t.getMerchantName());
            if ("unknown".equals(key)) continue;
            byMerchant.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
        }

        List<Map<String, Object>> detectedCandidates = new ArrayList<>();
        List<Map<String, Object>> costIncreaseWarnings = new ArrayList<>();

        for (Map.Entry<String, List<Transaction>> entry : byMerchant.entrySet()) {
            String merchantKey = entry.getKey();
            List<Transaction> txs = entry.getValue().stream()
                    .filter(t -> t.getCreatedAt() != null)
                    .sorted(Comparator.comparing(Transaction::getCreatedAt))
                    .toList();

            if (txs.size() < 2) continue;

            // Compute inter-payment intervals in days
            List<Long> intervals = new ArrayList<>();
            for (int i = 1; i < txs.size(); i++) {
                long days = ChronoUnit.DAYS.between(
                        txs.get(i - 1).getCreatedAt().toLocalDate(),
                        txs.get(i).getCreatedAt().toLocalDate()
                );
                if (days >= 1) intervals.add(days);
            }
            if (intervals.isEmpty()) continue;

            double avgInterval = intervals.stream().mapToLong(Long::longValue).average().orElse(0.0);
            String detectedCycle = classifyBillingCycle(avgInterval);
            if (detectedCycle == null) continue;

            List<Double> amounts = txs.stream().map(t -> t.getAmount().doubleValue()).toList();
            double latestAmt = amounts.get(amounts.size() - 1);
            double medianAmt = median(amounts);

            // Detect price hike across recurring payments (>= 15% above historical median)
            if (txs.size() >= 3 && medianAmt > 0 && latestAmt >= medianAmt * 1.15 && (latestAmt - medianAmt) >= 1.0) {
                double pct = ((latestAmt - medianAmt) / medianAmt) * 100.0;
                costIncreaseWarnings.add(Map.of(
                        "merchant", merchantKey,
                        "previous_typical_amount", round2(medianAmt),
                        "latest_amount", round2(latestAmt),
                        "increase_pct", round2(pct),
                        "message", String.format(Locale.US, "Recurring payment to '%s' increased by %.1f%% (from %.2f to %.2f).", merchantKey, pct, medianAmt, latestAmt)
                ));
            }

            boolean alreadyConfirmed = confirmedSubNames.stream()
                    .anyMatch(c -> c.contains(merchantKey) || merchantKey.contains(c));
            if (alreadyConfirmed || dismissedMerchants.contains(merchantKey)) {
                continue;
            }

            Transaction latest = txs.get(txs.size() - 1);
            LocalDate lastDate = latest.getCreatedAt().toLocalDate();
            LocalDate nextExpected = switch (detectedCycle) {
                case "WEEKLY" -> lastDate.plusDays(7);
                case "BIWEEKLY" -> lastDate.plusDays(14);
                case "QUARTERLY" -> lastDate.plusMonths(3);
                case "ANNUAL" -> lastDate.plusYears(1);
                default -> lastDate.plusMonths(1);
            };

            Map<String, Object> cand = new LinkedHashMap<>();
            cand.put("normalized_merchant", merchantKey);
            cand.put("display_name", latest.getMerchantName() != null ? latest.getMerchantName() : latest.getDescription());
            cand.put("estimated_amount", round2(latestAmt));
            cand.put("category", latest.getCategory() != null ? latest.getCategory() : "Subscriptions");
            cand.put("billing_cycle", detectedCycle);
            cand.put("occurrences", txs.size());
            cand.put("avg_interval_days", round2(avgInterval));
            cand.put("due_day", nextExpected.getDayOfMonth());
            cand.put("next_expected_date", nextExpected.toString());
            detectedCandidates.add(cand);
        }

        // Active subscriptions + upcoming 30-day payment dates
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> activeSubDetails = new ArrayList<>();
        List<Map<String, Object>> upcomingPayments = new ArrayList<>();
        Map<String, List<Subscription>> subsByCategory = new HashMap<>();

        double confirmedMonthly = 0.0;
        for (Subscription s : activeSubs) {
            double monthlyEq = FinancialIntelligenceService.normalizeMonthlySubscriptionCost(s).doubleValue();
            confirmedMonthly += monthlyEq;
            subsByCategory.computeIfAbsent(s.getCategory(), k -> new ArrayList<>()).add(s);

            LocalDate nextDue = computeNextDueDate(today, s.getDueDay());
            long daysUntil = ChronoUnit.DAYS.between(today, nextDue);

            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("id", s.getId());
            sm.put("name", s.getName());
            sm.put("amount", round2(s.getAmount().doubleValue()));
            sm.put("monthly_equivalent", round2(monthlyEq));
            sm.put("annual_equivalent", round2(monthlyEq * 12.0));
            sm.put("category", s.getCategory());
            sm.put("billing_cycle", s.getBillingCycle());
            sm.put("due_day", s.getDueDay());
            sm.put("next_due_date", nextDue.toString());
            sm.put("days_until_due", daysUntil);
            activeSubDetails.add(sm);

            if (daysUntil >= 0 && daysUntil <= 30) {
                upcomingPayments.add(sm);
            }
        }
        upcomingPayments.sort(Comparator.comparingLong(m -> ((Number) m.get("days_until_due")).longValue()));

        // Detect potentially redundant/duplicate active subscriptions in discretionary categories
        List<Map<String, Object>> redundancyWarnings = new ArrayList<>();
        for (Map.Entry<String, List<Subscription>> e : subsByCategory.entrySet()) {
            if (e.getValue().size() >= 2 && ("Subscriptions".equals(e.getKey()) || "Entertainment".equals(e.getKey()))) {
                redundancyWarnings.add(Map.of(
                        "category", e.getKey(),
                        "count", e.getValue().size(),
                        "subscriptions", e.getValue().stream().map(Subscription::getName).toList(),
                        "message", String.format(Locale.US, "You have %d active recurring plans in %s; review for potential overlap.", e.getValue().size(), e.getKey())
                ));
            }
        }

        double candidateMonthly = detectedCandidates.stream()
                .mapToDouble(c -> normalizeAmountByCycle(
                        ((Number) c.get("estimated_amount")).doubleValue(),
                        String.valueOf(c.get("billing_cycle"))
                )).sum();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("confirmed_subscriptions", activeSubDetails);
        out.put("detected_candidates", detectedCandidates);
        out.put("upcoming_payments", upcomingPayments);
        out.put("cost_increase_warnings", costIncreaseWarnings);
        out.put("redundancy_warnings", redundancyWarnings);
        out.put("confirmed_monthly_commitment", round2(confirmedMonthly));
        out.put("confirmed_annual_commitment", round2(confirmedMonthly * 12.0));
        out.put("estimated_total_monthly_including_detected", round2(confirmedMonthly + candidateMonthly));
        out.put("estimated_total_annual_including_detected", round2((confirmedMonthly + candidateMonthly) * 12.0));
        out.put("auto_cancellation_policy", "READ_ONLY_ADVISORY_NEVER_CANCELS_REAL_SUBSCRIPTIONS");
        return out;
    }

    public Subscription confirmDetectedPattern(
            String username,
            String name,
            BigDecimal amount,
            String category,
            String billingCycle,
            int dueDay
    ) {
        Subscription sub = new Subscription();
        sub.setUsername(username);
        sub.setName(name != null ? name.trim() : "Recurring Payment");
        sub.setAmount(amount != null && amount.compareTo(BigDecimal.ZERO) > 0 ? amount.setScale(4, RoundingMode.HALF_UP) : BigDecimal.ONE);
        sub.setCategory(CategoryService.isStandardExpenseCategory(category) ? CategoryService.normalizeCategory(category) : "Subscriptions");
        sub.setBillingCycle(billingCycle != null ? billingCycle.trim().toUpperCase(Locale.ROOT) : "MONTHLY");
        sub.setDueDay(Math.max(1, Math.min(31, dueDay)));
        sub.setActive(true);
        return subscriptionRepository.save(sub);
    }

    public void dismissDetectedPattern(String username, String normalizedMerchant) {
        if (normalizedMerchant == null || normalizedMerchant.isBlank()) return;
        String key = normalizedMerchant.trim().toLowerCase(Locale.ROOT);
        if (dismissedRepository.findByUsernameAndNormalizedMerchant(username, key).isEmpty()) {
            DismissedRecurringPattern drp = new DismissedRecurringPattern();
            drp.setUsername(username);
            drp.setNormalizedMerchant(key);
            dismissedRepository.save(drp);
        }
    }

    private String classifyBillingCycle(double avgDays) {
        if (avgDays >= 5.0 && avgDays <= 9.0) return "WEEKLY";
        if (avgDays >= 12.0 && avgDays <= 17.0) return "BIWEEKLY";
        if (avgDays >= 24.0 && avgDays <= 36.0) return "MONTHLY";
        if (avgDays >= 80.0 && avgDays <= 100.0) return "QUARTERLY";
        if (avgDays >= 350.0 && avgDays <= 380.0) return "ANNUAL";
        return null;
    }

    private double normalizeAmountByCycle(double amt, String cycle) {
        return switch (cycle) {
            case "WEEKLY" -> amt * 4.3333;
            case "BIWEEKLY" -> amt * 2.1667;
            case "QUARTERLY" -> amt / 3.0;
            case "ANNUAL" -> amt / 12.0;
            default -> amt;
        };
    }

    private LocalDate computeNextDueDate(LocalDate today, int dueDay) {
        int clamped = Math.max(1, Math.min(dueDay <= 0 ? 1 : dueDay, today.lengthOfMonth()));
        LocalDate candidate = today.withDayOfMonth(clamped);
        if (candidate.isBefore(today)) {
            LocalDate nextM = today.plusMonths(1);
            candidate = nextM.withDayOfMonth(Math.max(1, Math.min(dueDay <= 0 ? 1 : dueDay, nextM.lengthOfMonth())));
        }
        return candidate;
    }

    private double median(List<Double> vals) {
        List<Double> sorted = vals.stream().sorted().toList();
        int n = sorted.size();
        if (n == 0) return 0.0;
        if (n % 2 == 1) return sorted.get(n / 2);
        return (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
