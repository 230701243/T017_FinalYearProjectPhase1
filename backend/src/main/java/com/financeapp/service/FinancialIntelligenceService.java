package com.financeapp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.financeapp.model.*;
import com.financeapp.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class FinancialIntelligenceService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String NON_FRAUD_NOTE = "UNUSUAL_ACTIVITY_NOT_CONFIRMED_FRAUD";

    private final TransactionRepository transactionRepository;
    private final IncomeRepository incomeRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SavingsGoalRepository savingsGoalRepository;
    private final AnomalyAlertRepository anomalyAlertRepository;
    private final ExpensePredictionRepository expensePredictionRepository;
    private final MlModelEvaluationRepository mlModelEvaluationRepository;
    private final UserBehaviourProfileRepository userBehaviourProfileRepository;
    private final PythonMlClientService pythonMlClientService;

    @Autowired
    public FinancialIntelligenceService(
            TransactionRepository transactionRepository,
            IncomeRepository incomeRepository,
            SubscriptionRepository subscriptionRepository,
            SavingsGoalRepository savingsGoalRepository,
            AnomalyAlertRepository anomalyAlertRepository,
            ExpensePredictionRepository expensePredictionRepository,
            MlModelEvaluationRepository mlModelEvaluationRepository,
            UserBehaviourProfileRepository userBehaviourProfileRepository,
            PythonMlClientService pythonMlClientService
    ) {
        this.transactionRepository = transactionRepository;
        this.incomeRepository = incomeRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.savingsGoalRepository = savingsGoalRepository;
        this.anomalyAlertRepository = anomalyAlertRepository;
        this.expensePredictionRepository = expensePredictionRepository;
        this.mlModelEvaluationRepository = mlModelEvaluationRepository;
        this.userBehaviourProfileRepository = userBehaviourProfileRepository;
        this.pythonMlClientService = pythonMlClientService;
    }

    /**
     * Converts any subscription billing cycle into its equivalent monthly commitment (USD).
     */
    public static BigDecimal normalizeMonthlySubscriptionCost(Subscription sub) {
        if (sub == null || sub.getAmount() == null) {
            return BigDecimal.ZERO;
        }
        String cycle = sub.getBillingCycle() != null ? sub.getBillingCycle().trim().toUpperCase(Locale.ROOT) : "MONTHLY";
        return switch (cycle) {
            case "WEEKLY" -> sub.getAmount().multiply(BigDecimal.valueOf(4.3333));
            case "BIWEEKLY" -> sub.getAmount().multiply(BigDecimal.valueOf(2.1667));
            case "QUARTERLY" -> sub.getAmount().divide(BigDecimal.valueOf(3), 8, RoundingMode.HALF_UP);
            case "ANNUAL", "YEARLY" -> sub.getAmount().divide(BigDecimal.valueOf(12), 8, RoundingMode.HALF_UP);
            default -> sub.getAmount();
        };
    }

    public static BigDecimal sumNormalizedMonthlySubscriptions(List<Subscription> subs) {
        if (subs == null || subs.isEmpty()) return BigDecimal.ZERO;
        return subs.stream()
                .filter(Subscription::isActive)
                .map(FinancialIntelligenceService::normalizeMonthlySubscriptionCost)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public record IncomeEstimate(BigDecimal amount, String sourceMode) {}

    /**
     * Estimates monthly income using current month entries if present; otherwise falls back to
     * average across active months in the last 3 months so start-of-month doesn't distort projections.
     */
    public IncomeEstimate estimateMonthlyIncome(List<Income> incomes) {
        if (incomes == null || incomes.isEmpty()) {
            return new IncomeEstimate(BigDecimal.ZERO, "NO_INCOME_DATA");
        }
        YearMonth currentYM = YearMonth.now();
        BigDecimal currentMonthSum = incomes.stream()
                .filter(i -> i.getCreatedAt() != null && YearMonth.from(i.getCreatedAt()).equals(currentYM))
                .map(Income::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (currentMonthSum.compareTo(BigDecimal.ZERO) > 0) {
            return new IncomeEstimate(currentMonthSum, "CURRENT_MONTH");
        }

        // Rolling 3-month active average fallback
        List<YearMonth> recent = List.of(currentYM.minusMonths(1), currentYM.minusMonths(2), currentYM.minusMonths(3));
        Map<YearMonth, BigDecimal> byMonth = new HashMap<>();
        for (Income i : incomes) {
            if (i.getCreatedAt() == null) continue;
            YearMonth ym = YearMonth.from(i.getCreatedAt());
            if (recent.contains(ym)) {
                byMonth.merge(ym, i.getAmount(), BigDecimal::add);
            }
        }
        if (!byMonth.isEmpty()) {
            BigDecimal sum = byMonth.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal avg = sum.divide(BigDecimal.valueOf(byMonth.size()), 8, RoundingMode.HALF_UP);
            return new IncomeEstimate(avg, "ROLLING_3M_AVERAGE");
        }

        // Final fallback: average over all available income months
        Map<YearMonth, BigDecimal> allByMonth = new HashMap<>();
        for (Income i : incomes) {
            YearMonth ym = i.getCreatedAt() != null ? YearMonth.from(i.getCreatedAt()) : currentYM;
            allByMonth.merge(ym, i.getAmount(), BigDecimal::add);
        }
        BigDecimal total = allByMonth.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal avg = total.divide(BigDecimal.valueOf(Math.max(1, allByMonth.size())), 8, RoundingMode.HALF_UP);
        return new IncomeEstimate(avg, "HISTORICAL_AVERAGE");
    }

    // =====================================================================
    // MODULE 2: Advanced Expense Forecasting
    // =====================================================================

    public Map<String, Object> computeAdvancedForecast(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Subscription> subs = subscriptionRepository.findByUsernameAndIsActiveTrue(username);

        IncomeEstimate incEst = estimateMonthlyIncome(incomes);
        BigDecimal recurringMonthly = sumNormalizedMonthlySubscriptions(subs);

        Map<String, Object> pyReq = new LinkedHashMap<>();
        pyReq.put("transactions", toMlTransactionList(expenses));
        pyReq.put("monthly_income", incEst.amount().doubleValue());
        pyReq.put("recurring_commitments", recurringMonthly.doubleValue());

        Map<String, Object> result = pythonMlClientService.postJson("/api/ml/forecast/predict", pyReq)
                .orElseGet(() -> fallbackJavaForecast(expenses, incEst.amount().doubleValue(), recurringMonthly.doubleValue()));

        result.put("income_source_mode", incEst.sourceMode());
        persistPredictionSnapshot(username, result);
        return result;
    }

    public Map<String, Object> evaluateForecastModels(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        Map<String, Object> pyReq = Map.of("transactions", toMlTransactionList(expenses));

        Optional<Map<String, Object>> evalOpt = pythonMlClientService.postJson("/api/ml/forecast/evaluate", pyReq);
        if (evalOpt.isPresent()) {
            Map<String, Object> report = evalOpt.get();
            persistForecastEvaluation(username, report);
            return report;
        }
        return Map.of(
                "task_type", "FORECASTING",
                "status", "ML_SERVICE_OFFLINE",
                "message", "Python ML service is offline. Start ml-service on port 8001 to benchmark HistoricalAverage, LinearRegression, RandomForest, and GradientBoosting.",
                "models", List.of()
        );
    }

    private Map<String, Object> fallbackJavaForecast(List<Transaction> expenses, double monthlyIncome, double recurring) {
        YearMonth currentYM = YearMonth.now();
        YearMonth nextYM = currentYM.plusMonths(1);
        List<YearMonth> last6 = new ArrayList<>();
        for (int i = 5; i >= 0; i--) last6.add(currentYM.minusMonths(i));

        Map<YearMonth, Double> monthTotals = new LinkedHashMap<>();
        for (YearMonth ym : last6) monthTotals.put(ym, 0.0);
        Map<String, double[]> catMonths = new HashMap<>();

        for (Transaction t : expenses) {
            if (t.getCreatedAt() == null) continue;
            YearMonth ym = YearMonth.from(t.getCreatedAt());
            int idx = last6.indexOf(ym);
            if (idx >= 0) {
                monthTotals.merge(ym, t.getAmount().doubleValue(), Double::sum);
                String cat = t.getCategory() != null ? t.getCategory() : "Uncategorized";
                catMonths.computeIfAbsent(cat, k -> new double[6])[idx] += t.getAmount().doubleValue();
            }
        }

        double[] nonZeroMonths = monthTotals.values().stream().filter(v -> v > 0).mapToDouble(Double::doubleValue).toArray();
        double avgVar = nonZeroMonths.length > 0 ? Arrays.stream(nonZeroMonths).average().orElse(0.0) : 0.0;
        double std = 0.0;
        if (nonZeroMonths.length > 1) {
            double finalAvg = avgVar;
            std = Math.sqrt(Arrays.stream(nonZeroMonths).map(v -> Math.pow(v - finalAvg, 2)).average().orElse(0.0));
        } else {
            std = avgVar * 0.2;
        }

        List<Map<String, Object>> catForecasts = new ArrayList<>();
        List<Map<String, Object>> increasingTrends = new ArrayList<>();
        for (Map.Entry<String, double[]> e : catMonths.entrySet()) {
            double[] y = e.getValue();
            double yBar = Arrays.stream(y).average().orElse(0.0);
            double num = 0.0;
            for (int i = 0; i < 6; i++) num += (i + 1 - 3.5) * (y[i] - yBar);
            double slope = num / 17.5;
            double proj = Math.max(0.0, slope * 7.0 + (yBar - slope * 3.5));
            String trend = slope > Math.max(2.0, yBar * 0.08) ? "INCREASING" : (slope < -Math.max(2.0, yBar * 0.08) ? "DECREASING" : "STABLE");
            Map<String, Object> cf = new LinkedHashMap<>();
            cf.put("category", e.getKey());
            cf.put("projected_amount", round2(proj));
            cf.put("historical_average", round2(yBar));
            cf.put("monthly_slope", round2(slope));
            cf.put("trend", trend);
            catForecasts.add(cf);
            if ("INCREASING".equals(trend)) {
                increasingTrends.add(cf);
            }
        }
        catForecasts.sort((a, b) -> Double.compare(((Number) b.get("projected_amount")).doubleValue(), ((Number) a.get("projected_amount")).doubleValue()));

        double totalProj = avgVar + recurring;
        double margin = 1.645 * std;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("next_month", nextYM.toString());
        out.put("data_sufficiency", nonZeroMonths.length >= 3 ? "JAVA_FALLBACK" : "COLD_START");
        out.put("months_observed", nonZeroMonths.length);
        out.put("selected_model", "HistoricalAverageFallback");
        out.put("predicted_variable_expense", round2(avgVar));
        out.put("recurring_commitments", round2(recurring));
        out.put("predicted_total_expense", round2(totalProj));
        out.put("confidence_interval_90", List.of(round2(Math.max(0.0, avgVar - margin) + recurring), round2(avgVar + margin + recurring)));
        out.put("expected_income", round2(monthlyIncome));
        out.put("expected_savings", round2(monthlyIncome - totalProj));
        out.put("cash_flow_outlook", monthlyIncome >= totalProj ? "SURPLUS" : "DEFICIT");
        out.put("category_forecasts", catForecasts);
        out.put("increasing_trends", increasingTrends);
        out.put("model_comparison", List.of());
        out.put("actual_vs_predicted", List.of());
        out.put("methodology_note", "Fallback historical average computed in Java while Python ML service is unavailable.");
        return out;
    }

    // =====================================================================
    // MODULE 3: Personalized Financial Anomaly Detection
    // =====================================================================

    public Map<String, Object> detectAndSyncAnomalies(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        Map<String, Object> pyReq = Map.of("transactions", toMlTransactionList(expenses));

        Map<String, Object> mlRes = pythonMlClientService.postJson("/api/ml/anomalies/detect", pyReq)
                .orElseGet(() -> fallbackJavaAnomalyDetection(expenses));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> detected = mlRes.get("alerts") instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();

        // Sync detected alerts with database while preserving user acknowledgements
        List<AnomalyAlert> existing = anomalyAlertRepository.findByUsernameOrderByDetectedAtDesc(username);
        Map<String, AnomalyAlert> existingByKey = new HashMap<>();
        for (AnomalyAlert a : existing) {
            existingByKey.put(alertDedupKey(a.getTransactionId(), a.getAnomalyType(), a.getCategory()), a);
        }

        List<AnomalyAlert> savedAlerts = new ArrayList<>();
        for (Map<String, Object> item : detected) {
            Long txId = item.get("transaction_id") instanceof Number n ? n.longValue() : null;
            String type = String.valueOf(item.getOrDefault("anomaly_type", "UNUSUAL_ACTIVITY"));
            String cat = item.get("category") != null ? String.valueOf(item.get("category")) : null;
            String key = alertDedupKey(txId, type, cat);

            AnomalyAlert alert = existingByKey.getOrDefault(key, new AnomalyAlert());
            alert.setUsername(username);
            alert.setTransactionId(txId);
            alert.setCategory(cat);
            alert.setMerchantName(item.get("merchant_name") != null ? String.valueOf(item.get("merchant_name")) : null);
            alert.setAnomalyType(type);
            alert.setSeverity(String.valueOf(item.getOrDefault("severity", "MEDIUM")));
            alert.setExpectedMin(toBd(item.get("expected_min")));
            alert.setExpectedMax(toBd(item.get("expected_max")));
            alert.setActualAmount(toBd(item.get("actual_amount")));
            alert.setAnomalyScore(item.get("anomaly_score") instanceof Number n ? n.doubleValue() : 1.0);
            alert.setReason(String.valueOf(item.getOrDefault("reason", "")));
            alert.setSuggestedAction(String.valueOf(item.getOrDefault("suggested_action", "")));
            alert.setClassificationNote(NON_FRAUD_NOTE);
            savedAlerts.add(anomalyAlertRepository.save(alert));
        }

        List<AnomalyAlert> activeAlerts = savedAlerts.stream()
                .filter(a -> !a.isAcknowledged())
                .toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("transactions_analyzed", mlRes.getOrDefault("transactions_analyzed", expenses.size()));
        out.put("data_sufficiency", mlRes.getOrDefault("data_sufficiency", "LIMITED_HISTORY"));
        out.put("methodology_note", mlRes.getOrDefault("methodology_note", ""));
        out.put("active_alert_count", activeAlerts.size());
        out.put("total_alert_count", savedAlerts.size());
        out.put("alerts", savedAlerts);
        return out;
    }

    public AnomalyAlert acknowledgeAnomaly(String username, Long alertId) {
        AnomalyAlert alert = anomalyAlertRepository.findById(alertId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Anomaly alert not found"));
        if (!alert.getUsername().equals(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden: You can only update your own alerts.");
        }
        alert.setAcknowledged(true);
        return anomalyAlertRepository.save(alert);
    }

    public Map<String, Object> evaluateAnomalyModels(String username) {
        Optional<Map<String, Object>> evalOpt = pythonMlClientService.postJson("/api/ml/anomalies/evaluate", Map.of());
        if (evalOpt.isPresent()) {
            Map<String, Object> report = evalOpt.get();
            persistAnomalyEvaluation(username, report);
            return report;
        }
        return Map.of(
                "task_type", "ANOMALY_DETECTION",
                "status", "ML_SERVICE_OFFLINE",
                "message", "Python ML service is offline.",
                "models", List.of()
        );
    }

    private Map<String, Object> fallbackJavaAnomalyDetection(List<Transaction> expenses) {
        if (expenses.size() < 4) {
            return Map.of(
                    "alerts", List.of(),
                    "transactions_analyzed", expenses.size(),
                    "data_sufficiency", "COLD_START",
                    "methodology_note", "At least 4 transactions are needed to estimate personal spending baselines."
            );
        }
        Map<String, List<Double>> byCat = new HashMap<>();
        for (Transaction t : expenses) {
            byCat.computeIfAbsent(t.getCategory() != null ? t.getCategory() : "Uncategorized", k -> new ArrayList<>())
                    .add(t.getAmount().doubleValue());
        }
        List<Map<String, Object>> alerts = new ArrayList<>();
        for (Transaction t : expenses) {
            String cat = t.getCategory() != null ? t.getCategory() : "Uncategorized";
            List<Double> vals = byCat.getOrDefault(cat, List.of());
            if (vals.size() < 3) continue;
            List<Double> sorted = vals.stream().sorted().toList();
            double median = sorted.get(sorted.size() / 2);
            List<Double> absDevs = sorted.stream().map(v -> Math.abs(v - median)).sorted().toList();
            double mad = absDevs.get(absDevs.size() / 2);
            double scale = Math.max(1.4826 * mad, Math.max(1.0, median * 0.25));
            double z = (t.getAmount().doubleValue() - median) / scale;
            if (z >= 2.5) {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("transaction_id", t.getId());
                a.put("category", cat);
                a.put("merchant_name", t.getMerchantName());
                a.put("anomaly_type", "UNUSUALLY_HIGH_TRANSACTION");
                a.put("severity", z >= 4.0 ? "HIGH" : "MEDIUM");
                a.put("expected_min", round2(Math.max(0.0, median - 2.0 * scale)));
                a.put("expected_max", round2(median + 2.5 * scale));
                a.put("actual_amount", round2(t.getAmount().doubleValue()));
                a.put("anomaly_score", round2(z));
                a.put("reason", String.format(Locale.US, "'%s' (%.2f) is %.1fx robust deviations above your %s median (%.2f).",
                        t.getDescription(), t.getAmount().doubleValue(), z, cat, median));
                a.put("suggested_action", "Review transaction details to verify this unusual spend.");
                a.put("classification_note", NON_FRAUD_NOTE);
                alerts.add(a);
            }
        }
        return Map.of(
                "alerts", alerts,
                "transactions_analyzed", expenses.size(),
                "data_sufficiency", "JAVA_STATISTICAL_FALLBACK",
                "methodology_note", "Fallback per-user Z-score detection (non-fraud statistical anomaly)."
        );
    }

    // =====================================================================
    // MODULE 4: Financial Crisis & Cash-Flow Early Warning
    // =====================================================================

    public Map<String, Object> analyzeCrisisEarlyWarning(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Subscription> subs = subscriptionRepository.findByUsernameAndIsActiveTrue(username);
        List<SavingsGoal> goals = savingsGoalRepository.findByUsernameOrderByCreatedAtDesc(username);

        LocalDate today = LocalDate.now();
        YearMonth currentYM = YearMonth.now();
        YearMonth prevYM = currentYM.minusMonths(1);

        BigDecimal totalIncomeAll = incomes.stream().map(Income::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalExpensesAll = expenses.stream().map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal currentBalance = totalIncomeAll.subtract(totalExpensesAll);

        IncomeEstimate incEst = estimateMonthlyIncome(incomes);
        double monthlyIncome = incEst.amount().doubleValue();

        double currentMonthSpend = expenses.stream()
                .filter(e -> e.getCreatedAt() != null && YearMonth.from(e.getCreatedAt()).equals(currentYM))
                .mapToDouble(e -> e.getAmount().doubleValue())
                .sum();
        double prevMonthSpend = expenses.stream()
                .filter(e -> e.getCreatedAt() != null && YearMonth.from(e.getCreatedAt()).equals(prevYM))
                .mapToDouble(e -> e.getAmount().doubleValue())
                .sum();

        double recurringMonthly = sumNormalizedMonthlySubscriptions(subs).doubleValue();
        double totalCurrentOutflow = currentMonthSpend + recurringMonthly;
        double remainingMonthlyBalance = monthlyIncome - currentMonthSpend;
        double incomeToExpenseRatio = currentMonthSpend > 0 ? (monthlyIncome / currentMonthSpend) : (monthlyIncome > 0 ? 5.0 : 0.0);
        double savingsRatePct = monthlyIncome > 0 ? ((monthlyIncome - currentMonthSpend) / monthlyIncome) * 100.0 : -100.0;
        double expenseGrowthPct = prevMonthSpend > 0 ? ((currentMonthSpend - prevMonthSpend) / prevMonthSpend) * 100.0 : 0.0;
        double commitmentRatioPct = monthlyIncome > 0 ? (recurringMonthly / monthlyIncome) * 100.0 : (recurringMonthly > 0 ? 100.0 : 0.0);

        // Upcoming payments due within next 14 days
        List<Map<String, Object>> upcomingPayments = new ArrayList<>();
        double upcoming14DaysTotal = 0.0;
        for (Subscription s : subs) {
            if (s.getDueDay() <= 0) continue;
            int day = Math.min(s.getDueDay(), today.lengthOfMonth());
            LocalDate nextDue = today.withDayOfMonth(day);
            if (nextDue.isBefore(today)) {
                LocalDate nextMonth = today.plusMonths(1);
                nextDue = nextMonth.withDayOfMonth(Math.min(s.getDueDay(), nextMonth.lengthOfMonth()));
            }
            long daysUntil = ChronoUnit.DAYS.between(today, nextDue);
            if (daysUntil >= 0 && daysUntil <= 14) {
                double amt = s.getAmount().doubleValue();
                upcoming14DaysTotal += amt;
                upcomingPayments.add(Map.of(
                        "name", s.getName(),
                        "amount", round2(amt),
                        "due_date", nextDue.toString(),
                        "days_until_due", daysUntil
                ));
            }
        }

        // Emergency reserve runway in months
        double baselineMonthlyBurn = Math.max(1.0, Math.max(currentMonthSpend, prevMonthSpend) + recurringMonthly);
        double emergencyReserveMonths = currentBalance.doubleValue() > 0 ? currentBalance.doubleValue() / baselineMonthlyBurn : 0.0;

        // Evaluate 6 deterministic early-warning conditions
        List<Map<String, Object>> warnings = new ArrayList<>();
        List<String> contributingFactors = new ArrayList<>();
        List<String> preventiveActions = new ArrayList<>();
        int riskScore = 0;

        if (monthlyIncome > 0 && currentMonthSpend + recurringMonthly > monthlyIncome) {
            riskScore += 25;
            warnings.add(warning("POTENTIAL_MONTHLY_DEFICIT", "HIGH",
                    "Projected monthly outflow (expenses + recurring bills) exceeds estimated monthly income.",
                    "Pause discretionary spending immediately and defer non-essential purchases."));
            contributingFactors.add("Monthly outflow exceeds estimated income");
            preventiveActions.add("Trim discretionary categories to restore a positive monthly surplus.");
        }

        if (currentBalance.doubleValue() < upcoming14DaysTotal || remainingMonthlyBalance < upcoming14DaysTotal) {
            riskScore += 20;
            warnings.add(warning("INSUFFICIENT_REMAINING_BALANCE", "HIGH",
                    String.format(Locale.US, "Upcoming 14-day recurring bills (%.2f) exceed comfortable remaining buffer.", upcoming14DaysTotal),
                    "Reserve funds now to cover upcoming scheduled bills before discretionary spend."));
            contributingFactors.add("Tight remaining balance against upcoming 14-day commitments");
            preventiveActions.add("Earmark funds for bills due within the next 14 days.");
        }

        if (commitmentRatioPct > 35.0) {
            riskScore += 15;
            warnings.add(warning("INCREASING_COMMITMENTS", "MEDIUM",
                    String.format(Locale.US, "Fixed recurring commitments consume %.1f%% of estimated monthly income.", commitmentRatioPct),
                    "Audit active subscriptions and cancel underutilized recurring plans."));
            contributingFactors.add(String.format(Locale.US, "High fixed commitment ratio (%.1f%%)", commitmentRatioPct));
            preventiveActions.add("Review recurring subscriptions and reduce fixed commitments below 30% of income.");
        }

        if (monthlyIncome > 0 && savingsRatePct < 10.0) {
            riskScore += 15;
            warnings.add(warning("DECLINING_OR_LOW_SAVINGS", savingsRatePct < 0 ? "HIGH" : "MEDIUM",
                    String.format(Locale.US, "Current savings rate is %.1f%% (below recommended 20%% resilience target).", savingsRatePct),
                    "Automate a fixed transfer toward savings right after income arrives."));
            contributingFactors.add(String.format(Locale.US, "Low savings rate (%.1f%%)", savingsRatePct));
            preventiveActions.add("Target at least a 15-20% monthly savings rate.");
        }

        if (expenseGrowthPct > 20.0 && prevMonthSpend > 0) {
            riskScore += 15;
            warnings.add(warning("HIGH_EXPENSE_GROWTH", "MEDIUM",
                    String.format(Locale.US, "Expenses grew by +%.1f%% compared to last month.", expenseGrowthPct),
                    "Inspect top growing categories to identify one-off spikes vs recurring drift."));
            contributingFactors.add(String.format(Locale.US, "Rapid MoM expense growth (+%.1f%%)", expenseGrowthPct));
            preventiveActions.add("Set a soft weekly spending cap on your fastest-growing category.");
        }

        if (emergencyReserveMonths < 1.5 && !expenses.isEmpty()) {
            riskScore += 10;
            warnings.add(warning("LOW_EMERGENCY_RESERVE", emergencyReserveMonths < 0.5 ? "HIGH" : "MEDIUM",
                    String.format(Locale.US, "Net balance covers only %.1f months of baseline expenses (recommended >= 3 months).", emergencyReserveMonths),
                    "Prioritize building an emergency reserve before taking on new EMIs."));
            contributingFactors.add(String.format(Locale.US, "Low emergency runway (%.1f months)", emergencyReserveMonths));
            preventiveActions.add("Build liquid emergency reserves toward 3 months of essential outflow.");
        }

        // Goal feasibility warning
        double monthlySurplus = Math.max(0.0, monthlyIncome - totalCurrentOutflow);
        for (SavingsGoal g : goals) {
            if (g.getTargetDate() == null || !g.getTargetDate().isAfter(today)) continue;
            BigDecimal remaining = g.getTargetAmount().subtract(g.getCurrentAmount());
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) continue;
            long monthsLeft = Math.max(1, ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(g.getTargetDate())));
            double requiredMonthly = remaining.doubleValue() / monthsLeft;
            if (requiredMonthly > monthlySurplus && monthlySurplus >= 0) {
                warnings.add(warning("GOAL_AT_RISK", "MEDIUM",
                        String.format(Locale.US, "Goal '%s' needs %.2f/mo over %d month(s), above current monthly surplus (%.2f).",
                                g.getName(), requiredMonthly, monthsLeft, monthlySurplus),
                        "Use the Counterfactual Planner to adjust spending or extend target date."));
                contributingFactors.add("Savings goal '" + g.getName() + "' behind required monthly pace");
                break;
            }
        }

        riskScore = Math.min(100, Math.max(0, riskScore));
        String riskLevel = riskScore >= 55 ? "HIGH" : (riskScore >= 25 ? "MEDIUM" : "LOW");

        // Expected future balance for next 3 months using historical average + recurring
        Map<String, Object> advForecast = computeAdvancedForecast(username);
        double projOutflow = advForecast.get("predicted_total_expense") instanceof Number n ? n.doubleValue() : totalCurrentOutflow;
        List<Map<String, Object>> futureBalances = new ArrayList<>();
        double running = currentBalance.doubleValue();
        for (int m = 1; m <= 3; m++) {
            running += (monthlyIncome - projOutflow);
            futureBalances.add(Map.of(
                    "month", currentYM.plusMonths(m).toString(),
                    "projected_balance", round2(running),
                    "projected_net_flow", round2(monthlyIncome - projOutflow)
            ));
        }

        Map<String, Object> indicators = new LinkedHashMap<>();
        indicators.put("remaining_monthly_balance", round2(remainingMonthlyBalance));
        indicators.put("current_net_balance", round2(currentBalance.doubleValue()));
        indicators.put("estimated_monthly_income", round2(monthlyIncome));
        indicators.put("income_source_mode", incEst.sourceMode());
        indicators.put("current_month_expenses", round2(currentMonthSpend));
        indicators.put("recurring_monthly_commitments", round2(recurringMonthly));
        indicators.put("income_to_expense_ratio", round2(incomeToExpenseRatio));
        indicators.put("monthly_savings_rate_pct", round2(savingsRatePct));
        indicators.put("mom_expense_growth_pct", round2(expenseGrowthPct));
        indicators.put("emergency_reserve_months", round2(emergencyReserveMonths));
        indicators.put("upcoming_14d_bills_total", round2(upcoming14DaysTotal));

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("risk_level", riskLevel);
        resp.put("risk_score", riskScore);
        resp.put("indicators", indicators);
        resp.put("upcoming_payments", upcomingPayments);
        resp.put("warnings", warnings);
        resp.put("contributing_factors", contributingFactors);
        resp.put("expected_future_balances", futureBalances);
        resp.put("preventive_actions", preventiveActions);
        resp.put("methodology", "Deterministic heuristic cash-flow ratio and rule-based threshold engine combined with empirical expenditure forecast.");
        resp.put("limitations", "Heuristic early-warning indicators are not clinically or actuarially calibrated crisis probabilities and depend on accurate user-logged income, expenses, and recurring due dates.");
        return resp;
    }

    private Map<String, Object> warning(String code, String severity, String message, String action) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("severity", severity);
        m.put("message", message);
        m.put("recommended_action", action);
        return m;
    }

    private List<Map<String, Object>> toMlTransactionList(List<Transaction> expenses) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Transaction t : expenses) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", t.getId());
            row.put("amount", t.getAmount() != null ? t.getAmount().doubleValue() : 0.0);
            row.put("description", t.getDescription());
            row.put("merchant_name", t.getMerchantName());
            row.put("category", t.getCategory() != null ? t.getCategory() : "Uncategorized");
            row.put("created_at", t.getCreatedAt() != null ? t.getCreatedAt().toString() : null);
            list.add(row);
        }
        return list;
    }

    private void persistPredictionSnapshot(String username, Map<String, Object> result) {
        try {
            ExpensePrediction pred = new ExpensePrediction();
            pred.setUsername(username);
            pred.setTargetMonth(String.valueOf(result.getOrDefault("next_month", YearMonth.now().plusMonths(1).toString())));
            pred.setSelectedModel(String.valueOf(result.getOrDefault("selected_model", "HistoricalAverage")));
            pred.setDataSufficiency(String.valueOf(result.getOrDefault("data_sufficiency", "UNKNOWN")));
            pred.setPredictedVariableExpense(toBd(result.get("predicted_variable_expense")));
            pred.setRecurringCommitments(toBd(result.get("recurring_commitments")));
            pred.setPredictedTotalExpense(toBd(result.get("predicted_total_expense")));
            pred.setExpectedIncome(toBd(result.get("expected_income")));
            pred.setExpectedSavings(toBd(result.get("expected_savings")));
            Object ciObj = result.get("confidence_interval_90");
            if (ciObj instanceof List<?> ci && ci.size() >= 2) {
                pred.setCiLow(toBd(ci.get(0)));
                pred.setCiHigh(toBd(ci.get(1)));
            } else {
                pred.setCiLow(pred.getPredictedTotalExpense());
                pred.setCiHigh(pred.getPredictedTotalExpense());
            }
            pred.setDetailsJson(OBJECT_MAPPER.writeValueAsString(result));
            expensePredictionRepository.save(pred);
        } catch (Exception ignored) {
        }
    }

    private void persistForecastEvaluation(String username, Map<String, Object> report) {
        Object modelsObj = report.get("models");
        if (!(modelsObj instanceof List<?> list)) return;
        String json;
        try {
            json = OBJECT_MAPPER.writeValueAsString(report);
        } catch (Exception e) {
            json = "{}";
        }
        String dsType = String.valueOf(report.getOrDefault("dataset_type", "SYNTHETIC_BENCHMARK"));
        int months = report.get("total_months") instanceof Number n ? n.intValue() : 0;
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) continue;
            MlModelEvaluation eval = new MlModelEvaluation();
            eval.setUsername(username);
            eval.setTaskType("FORECASTING");
            eval.setTransactionType("EXPENSE");
            eval.setModelName(String.valueOf(m.get("model_name")));
            eval.setDatasetType(dsType);
            eval.setSampleCount(months);
            eval.setMetricsJson(json);
            mlModelEvaluationRepository.save(eval);
        }
    }

    private void persistAnomalyEvaluation(String username, Map<String, Object> report) {
        Object modelsObj = report.get("models");
        if (!(modelsObj instanceof List<?> list)) return;
        String json;
        try {
            json = OBJECT_MAPPER.writeValueAsString(report);
        } catch (Exception e) {
            json = "{}";
        }
        String dsType = String.valueOf(report.getOrDefault("dataset_type", "SYNTHETIC_BENCHMARK"));
        int samples = report.get("total_samples") instanceof Number n ? n.intValue() : 0;
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) continue;
            MlModelEvaluation eval = new MlModelEvaluation();
            eval.setUsername(username);
            eval.setTaskType("ANOMALY_DETECTION");
            eval.setTransactionType("EXPENSE");
            eval.setModelName(String.valueOf(m.get("model_name")));
            eval.setDatasetType(dsType);
            eval.setSampleCount(samples);
            eval.setPrecisionMacro(m.get("precision") instanceof Number n ? n.doubleValue() : null);
            eval.setRecallMacro(m.get("recall") instanceof Number n ? n.doubleValue() : null);
            eval.setMacroF1(m.get("f1_score") instanceof Number n ? n.doubleValue() : null);
            eval.setMetricsJson(json);
            mlModelEvaluationRepository.save(eval);
        }
    }

    private String alertDedupKey(Long txId, String type, String cat) {
        return (txId != null ? txId.toString() : "AGG") + "|" + type + "|" + (cat != null ? cat : "");
    }

    private BigDecimal toBd(Object val) {
        if (val instanceof BigDecimal b) return b;
        if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue()).setScale(4, RoundingMode.HALF_UP);
        return BigDecimal.ZERO;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    // =====================================================================
    // MODULE 12: Adaptive Financial Behaviour Learning & Concept Drift
    // =====================================================================

    public Map<String, Object> analyzeBehaviourProfile(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Subscription> subs = subscriptionRepository.findByUsernameAndIsActiveTrue(username);
        List<SavingsGoal> goals = savingsGoalRepository.findByUsernameOrderByCreatedAtDesc(username);

        IncomeEstimate incEst = estimateMonthlyIncome(incomes);
        double recurringMonthly = sumNormalizedMonthlySubscriptions(subs).doubleValue();

        Map<String, Object> pyReq = new LinkedHashMap<>();
        pyReq.put("transactions", toMlTransactionList(expenses));
        pyReq.put("monthly_income", incEst.amount().doubleValue());
        pyReq.put("recurring_commitments", recurringMonthly);
        pyReq.put("has_active_goals", !goals.isEmpty());

        Map<String, Object> profile = pythonMlClientService.postJson("/api/ml/behaviour/analyze", pyReq)
                .orElseGet(() -> fallbackJavaBehaviour(expenses, incEst.amount().doubleValue(), recurringMonthly, !goals.isEmpty()));

        persistBehaviourProfile(username, profile);
        return profile;
    }

    public Map<String, Object> evaluateBehaviourClustering(String username) {
        Optional<Map<String, Object>> evalOpt = pythonMlClientService.postJson("/api/ml/behaviour/evaluate", Map.of());
        if (evalOpt.isPresent()) {
            Map<String, Object> report = evalOpt.get();
            persistClusteringEvaluation(username, report);
            return report;
        }
        return Map.of(
                "task_type", "BEHAVIOUR_CLUSTERING",
                "status", "ML_SERVICE_OFFLINE",
                "message", "Python ML service is offline.",
                "k_sweep", List.of()
        );
    }

    // =====================================================================
    // MODULE 7 & 17: SHAP Explainable AI & Research Ablation Studies
    // =====================================================================

    public Map<String, Object> explainCategorizationWithShap(String username, String description, String merchantName, Double amount) {
        List<Map<String, Object>> training = new ArrayList<>();
        for (Transaction t : transactionRepository.findByUsernameAndIsManuallyCategorizedTrue(username)) {
            if (CategoryService.isStandardExpenseCategory(t.getCategory()) && !"Uncategorized".equalsIgnoreCase(t.getCategory())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("description", t.getDescription());
                row.put("merchant_name", t.getMerchantName());
                row.put("amount", t.getAmount() != null ? t.getAmount().doubleValue() : 0.0);
                row.put("transaction_date", t.getCreatedAt() != null ? t.getCreatedAt().toString() : null);
                row.put("category", CategoryService.normalizeCategory(t.getCategory()));
                training.add(row);
            }
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("description", description != null ? description : "");
        req.put("merchant_name", merchantName);
        req.put("amount", amount != null ? amount : 0.0);
        req.put("transaction_type", "EXPENSE");
        req.put("training_examples", training);

        return pythonMlClientService.postJson("/api/ml/explain/categorize", req)
                .orElseGet(() -> Map.of(
                        "status", "ML_SERVICE_OFFLINE",
                        "natural_language_summary", "Python SHAP service is offline. Start ml-service on port 8001 for real SHAP LinearExplainer values.",
                        "local_contributions", List.of(),
                        "global_importance", List.of()
                ));
    }

    public Map<String, Object> explainForecastWithShap(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        return pythonMlClientService.postJson("/api/ml/explain/forecast", Map.of("transactions", toMlTransactionList(expenses)))
                .orElseGet(() -> Map.of(
                        "status", "ML_SERVICE_OFFLINE",
                        "natural_language_summary", "Python SHAP service is offline. Start ml-service on port 8001 for TreeExplainer forecast attributions.",
                        "local_contributions", List.of(),
                        "global_importance", List.of()
                ));
    }

    public Map<String, Object> explainAnomalyWithShap(String username, Long targetTransactionId) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("transactions", toMlTransactionList(expenses));
        req.put("target_transaction_id", targetTransactionId);
        return pythonMlClientService.postJson("/api/ml/explain/anomaly", req)
                .orElseGet(() -> Map.of(
                        "status", "ML_SERVICE_OFFLINE",
                        "natural_language_summary", "Python SHAP service is offline. Start ml-service on port 8001 for IsolationForest TreeExplainer attributions.",
                        "local_contributions", List.of(),
                        "global_importance", List.of()
                ));
    }

    public Map<String, Object> runCategorizationAblation(String transactionType) {
        String path = "/api/ml/research/ablation?transaction_type=" + ("INCOME".equalsIgnoreCase(transactionType) ? "INCOME" : "EXPENSE");
        return pythonMlClientService.postJson(path, Map.of())
                .orElseGet(() -> Map.of(
                        "task_type", "ABLATION_STUDY_CATEGORIZATION",
                        "status", "ML_SERVICE_OFFLINE",
                        "results", List.of()
                ));
    }

    private Map<String, Object> fallbackJavaBehaviour(List<Transaction> expenses, double monthlyIncome, double recurring, boolean hasGoals) {
        if (expenses.isEmpty()) {
            return Map.of(
                    "data_sufficiency", "NO_DATA",
                    "analytical_pattern", "Insufficient Data",
                    "analytical_description", "Add transactions to build a financial behaviour profile.",
                    "kmeans_cluster_id", 0,
                    "drift_monitoring", Map.of("status", "INSUFFICIENT_HISTORY_FOR_DRIFT", "drift_detected", false)
            );
        }
        double totalSpend = expenses.stream().mapToDouble(t -> t.getAmount().doubleValue()).sum();
        Set<YearMonth> months = expenses.stream().filter(t -> t.getCreatedAt() != null).map(t -> YearMonth.from(t.getCreatedAt())).collect(Collectors.toSet());
        double avgSpend = totalSpend / Math.max(1, months.size()) + recurring;
        double savingsRate = monthlyIncome > 0 ? (monthlyIncome - avgSpend) / monthlyIncome : 0.0;
        String pattern = savingsRate >= 0.25 ? (hasGoals ? "Goal-Oriented Saver Pattern" : "Consistent Saver Pattern") : "Essential-Expense-Heavy Pattern";

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("data_sufficiency", months.size() >= 3 ? "JAVA_FALLBACK" : "LIMITED_HISTORY");
        out.put("analytical_pattern", pattern);
        out.put("analytical_description", "Analytical observation derived from observed savings rate and spending mix.");
        out.put("kmeans_cluster_id", savingsRate >= 0.25 ? 0 : 2);
        out.put("drift_monitoring", Map.of(
                "status", months.size() >= 4 ? "STABLE_DISTRIBUTION" : "INSUFFICIENT_HISTORY_FOR_DRIFT",
                "drift_detected", false,
                "months_observed", months.size()
        ));
        return out;
    }

    private void persistBehaviourProfile(String username, Map<String, Object> profile) {
        try {
            UserBehaviourProfile ubp = new UserBehaviourProfile();
            ubp.setUsername(username);
            ubp.setAnalyticalPattern(String.valueOf(profile.getOrDefault("analytical_pattern", "Insufficient Data")));
            ubp.setAnalyticalDescription(String.valueOf(profile.getOrDefault("analytical_description", "")));
            ubp.setKmeansClusterId(profile.get("kmeans_cluster_id") instanceof Number n ? n.intValue() : 0);
            ubp.setCohortSilhouetteScore(profile.get("cohort_silhouette_score") instanceof Number n ? n.doubleValue() : null);
            @SuppressWarnings("unchecked")
            Map<String, Object> drift = profile.get("drift_monitoring") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();
            ubp.setDriftStatus(String.valueOf(drift.getOrDefault("status", "UNKNOWN")));
            ubp.setDriftDetected(Boolean.TRUE.equals(drift.get("drift_detected")));
            ubp.setDetailsJson(OBJECT_MAPPER.writeValueAsString(profile));
            userBehaviourProfileRepository.save(ubp);
        } catch (Exception ignored) {
        }
    }

    private void persistClusteringEvaluation(String username, Map<String, Object> report) {
        try {
            MlModelEvaluation eval = new MlModelEvaluation();
            eval.setUsername(username);
            eval.setTaskType("BEHAVIOUR_CLUSTERING");
            eval.setTransactionType("EXPENSE");
            eval.setModelName("KMeans_k=" + report.getOrDefault("best_k", 5));
            eval.setDatasetType(String.valueOf(report.getOrDefault("dataset_type", "SYNTHETIC_BENCHMARK")));
            eval.setSampleCount(report.get("total_profiles") instanceof Number n ? n.intValue() : 0);
            eval.setAccuracy(report.get("best_silhouette_score") instanceof Number n ? n.doubleValue() : null);
            eval.setMetricsJson(OBJECT_MAPPER.writeValueAsString(report));
            mlModelEvaluationRepository.save(eval);
        } catch (Exception ignored) {
        }
    }
}
