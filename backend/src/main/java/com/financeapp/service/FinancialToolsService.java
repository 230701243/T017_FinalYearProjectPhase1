package com.financeapp.service;

import com.financeapp.model.*;
import com.financeapp.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.*;

/**
 * Verified Backend Financial Tool Registry for Module 13 (Gemini Assistant).
 * All figures are computed deterministically from the authenticated user's persisted
 * records and converted into the user's preferred display currency via CurrencyConversionService.
 * Never exposes PII (username, email, DB IDs) or another user's records.
 */
@Service
public class FinancialToolsService {

    private final TransactionRepository transactionRepository;
    private final IncomeRepository incomeRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SavingsGoalRepository savingsGoalRepository;
    private final UserRepository userRepository;
    private final CurrencyConversionService currencyConversionService;
    private final FinancialIntelligenceService intelligenceService;
    private final DigitalTwinAndResilienceService digitalTwinService;
    private final RecurringPaymentIntelligenceService recurringService;

    @Autowired
    public FinancialToolsService(
            TransactionRepository transactionRepository,
            IncomeRepository incomeRepository,
            SubscriptionRepository subscriptionRepository,
            SavingsGoalRepository savingsGoalRepository,
            UserRepository userRepository,
            CurrencyConversionService currencyConversionService,
            FinancialIntelligenceService intelligenceService,
            DigitalTwinAndResilienceService digitalTwinService,
            RecurringPaymentIntelligenceService recurringService
    ) {
        this.transactionRepository = transactionRepository;
        this.incomeRepository = incomeRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.savingsGoalRepository = savingsGoalRepository;
        this.userRepository = userRepository;
        this.currencyConversionService = currencyConversionService;
        this.intelligenceService = intelligenceService;
        this.digitalTwinService = digitalTwinService;
        this.recurringService = recurringService;
    }

    public String getPreferredCurrency(String username) {
        if (username != null && userRepository != null) {
            return userRepository.findByUsername(username)
                    .map(User::getPreferredCurrency)
                    .filter(c -> !c.isBlank())
                    .map(c -> c.trim().toUpperCase(Locale.ROOT))
                    .orElse("USD");
        }
        return "USD";
    }

    private double convertUsd(double usdAmount, String currency) {
        var display = currencyConversionService.convertUsd(BigDecimal.valueOf(usdAmount), currency);
        return display.convertedAmount().doubleValue();
    }

    public Map<String, Object> getMonthlyIncome(String username) {
        String cur = getPreferredCurrency(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        YearMonth nowYM = YearMonth.now();
        double currentMonthUsd = incomes.stream()
                .filter(i -> i.getCreatedAt() != null && YearMonth.from(i.getCreatedAt()).equals(nowYM))
                .mapToDouble(i -> i.getAmount().doubleValue()).sum();
        var est = intelligenceService.estimateMonthlyIncome(incomes);
        return Map.of(
                "tool", "getMonthlyIncome",
                "currency", cur,
                "current_month_income", convertUsd(currentMonthUsd, cur),
                "estimated_monthly_income", convertUsd(est.amount().doubleValue(), cur),
                "income_source_mode", est.sourceMode()
        );
    }

    public Map<String, Object> getMonthlyExpenses(String username) {
        String cur = getPreferredCurrency(username);
        List<Transaction> txs = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        YearMonth nowYM = YearMonth.now();
        YearMonth prevYM = nowYM.minusMonths(1);
        double curUsd = txs.stream()
                .filter(t -> t.getCreatedAt() != null && YearMonth.from(t.getCreatedAt()).equals(nowYM))
                .mapToDouble(t -> t.getAmount().doubleValue()).sum();
        double prevUsd = txs.stream()
                .filter(t -> t.getCreatedAt() != null && YearMonth.from(t.getCreatedAt()).equals(prevYM))
                .mapToDouble(t -> t.getAmount().doubleValue()).sum();
        double momPct = prevUsd > 0 ? Math.round(((curUsd - prevUsd) / prevUsd) * 1000.0) / 10.0 : 0.0;
        return Map.of(
                "tool", "getMonthlyExpenses",
                "currency", cur,
                "current_month_expenses", convertUsd(curUsd, cur),
                "previous_month_expenses", convertUsd(prevUsd, cur),
                "mom_change_pct", momPct
        );
    }

    public Map<String, Object> getCategoryWiseExpenses(String username) {
        String cur = getPreferredCurrency(username);
        List<Transaction> txs = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        YearMonth nowYM = YearMonth.now();
        Map<String, Double> allTime = new LinkedHashMap<>();
        Map<String, Double> currentMonth = new LinkedHashMap<>();
        for (Transaction t : txs) {
            String cat = t.getCategory() != null ? t.getCategory() : "Uncategorized";
            allTime.merge(cat, t.getAmount().doubleValue(), Double::sum);
            if (t.getCreatedAt() != null && YearMonth.from(t.getCreatedAt()).equals(nowYM)) {
                currentMonth.merge(cat, t.getAmount().doubleValue(), Double::sum);
            }
        }
        Map<String, Double> convertedCurrent = new LinkedHashMap<>();
        currentMonth.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                .forEach(e -> convertedCurrent.put(e.getKey(), convertUsd(e.getValue(), cur)));
        Map<String, Double> convertedAll = new LinkedHashMap<>();
        allTime.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                .forEach(e -> convertedAll.put(e.getKey(), convertUsd(e.getValue(), cur)));

        String topCategory = convertedCurrent.isEmpty()
                ? (convertedAll.isEmpty() ? "None" : convertedAll.keySet().iterator().next())
                : convertedCurrent.keySet().iterator().next();

        return Map.of(
                "tool", "getCategoryWiseExpenses",
                "currency", cur,
                "top_category", topCategory,
                "current_month_by_category", convertedCurrent,
                "overall_by_category", convertedAll
        );
    }

    public Map<String, Object> getSavingsSummary(String username) {
        String cur = getPreferredCurrency(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Transaction> txs = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        double totalInc = incomes.stream().mapToDouble(i -> i.getAmount().doubleValue()).sum();
        double totalExp = txs.stream().mapToDouble(t -> t.getAmount().doubleValue()).sum();
        double balanceUsd = totalInc - totalExp;

        YearMonth nowYM = YearMonth.now();
        double mInc = incomes.stream().filter(i -> i.getCreatedAt() != null && YearMonth.from(i.getCreatedAt()).equals(nowYM))
                .mapToDouble(i -> i.getAmount().doubleValue()).sum();
        double mExp = txs.stream().filter(t -> t.getCreatedAt() != null && YearMonth.from(t.getCreatedAt()).equals(nowYM))
                .mapToDouble(t -> t.getAmount().doubleValue()).sum();
        double mSavings = mInc - mExp;
        double rate = mInc > 0 ? Math.round((mSavings / mInc) * 1000.0) / 10.0 : 0.0;

        return Map.of(
                "tool", "getSavingsSummary",
                "currency", cur,
                "net_balance", convertUsd(balanceUsd, cur),
                "monthly_savings", convertUsd(mSavings, cur),
                "monthly_savings_rate_pct", rate
        );
    }

    public Map<String, Object> getFinancialResilienceScore(String username) {
        Map<String, Object> res = digitalTwinService.calculateResilienceScore(username, null);
        return Map.of(
                "tool", "getFinancialResilienceScore",
                "total_score", res.get("total_score"),
                "grade", res.get("grade"),
                "weak_areas", res.get("weak_areas"),
                "recommendations", res.get("recommendations")
        );
    }

    public Map<String, Object> getExpenseForecast(String username) {
        String cur = getPreferredCurrency(username);
        Map<String, Object> f = intelligenceService.computeAdvancedForecast(username);
        return Map.of(
                "tool", "getExpenseForecast",
                "currency", cur,
                "next_month", f.get("next_month"),
                "selected_model", f.get("selected_model"),
                "predicted_total_expense", convertUsd(((Number) f.get("predicted_total_expense")).doubleValue(), cur),
                "expected_income", convertUsd(((Number) f.get("expected_income")).doubleValue(), cur),
                "expected_savings", convertUsd(((Number) f.get("expected_savings")).doubleValue(), cur),
                "cash_flow_outlook", f.get("cash_flow_outlook"),
                "increasing_trends", f.get("increasing_trends")
        );
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getAnomalyAlerts(String username) {
        String cur = getPreferredCurrency(username);
        Map<String, Object> anom = intelligenceService.detectAndSyncAnomalies(username);
        List<AnomalyAlert> alerts = (List<AnomalyAlert>) anom.get("alerts");
        List<Map<String, Object>> summaryAlerts = alerts.stream().limit(5).map(a -> Map.<String, Object>of(
                "anomaly_type", a.getAnomalyType(),
                "severity", a.getSeverity(),
                "category", a.getCategory() != null ? a.getCategory() : "",
                "actual_amount", convertUsd(a.getActualAmount().doubleValue(), cur),
                "reason", a.getReason(),
                "suggested_action", a.getSuggestedAction()
        )).toList();

        Map<String, Object> warning = intelligenceService.analyzeCrisisEarlyWarning(username);
        return Map.of(
                "tool", "getAnomalyAlerts",
                "currency", cur,
                "active_alert_count", anom.get("active_alert_count"),
                "alerts", summaryAlerts,
                "early_warning_risk_level", warning.get("risk_level"),
                "early_warning_signals", warning.get("warnings")
        );
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> simulateFinancialScenario(String username, Map<String, Object> params) {
        String cur = getPreferredCurrency(username);
        Map<String, Object> sim = digitalTwinService.simulateDigitalTwin(username, params);
        Map<String, Object> base = (Map<String, Object>) sim.get("baseline");
        Map<String, Object> simulated = (Map<String, Object>) sim.get("simulated");
        Map<String, Object> delta = (Map<String, Object>) sim.get("delta");

        return Map.of(
                "tool", "simulateFinancialScenario",
                "currency", cur,
                "baseline_monthly_savings", convertUsd(((Number) base.get("monthly_savings")).doubleValue(), cur),
                "simulated_monthly_savings", convertUsd(((Number) simulated.get("monthly_savings")).doubleValue(), cur),
                "monthly_savings_diff", convertUsd(((Number) delta.get("monthly_savings_diff")).doubleValue(), cur),
                "horizon_balance_diff", convertUsd(((Number) delta.get("horizon_balance_diff")).doubleValue(), cur),
                "potential_risks", sim.get("potential_risks"),
                "goal_completion_comparison", sim.get("goal_completion_comparison")
        );
    }

    public Map<String, Object> getSavingsGoalProgress(String username) {
        String cur = getPreferredCurrency(username);
        List<SavingsGoal> goals = savingsGoalRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Map<String, Object>> goalSummaries = goals.stream().map(g -> {
            double target = convertUsd(g.getTargetAmount().doubleValue(), cur);
            double current = convertUsd(g.getCurrentAmount().doubleValue(), cur);
            double pct = g.getTargetAmount().doubleValue() > 0
                    ? Math.min(100.0, Math.round((g.getCurrentAmount().doubleValue() / g.getTargetAmount().doubleValue()) * 1000.0) / 10.0)
                    : 0.0;
            return Map.<String, Object>of(
                    "name", g.getName(),
                    "priority", g.getPriority(),
                    "target_amount", target,
                    "current_amount", current,
                    "progress_pct", pct,
                    "target_date", g.getTargetDate() != null ? g.getTargetDate().toString() : "None"
            );
        }).toList();
        return Map.of("tool", "getSavingsGoalProgress", "currency", cur, "goals", goalSummaries);
    }

    public Map<String, Object> getRecurringPayments(String username) {
        String cur = getPreferredCurrency(username);
        Map<String, Object> rec = recurringService.analyzeRecurringPayments(username);
        return Map.of(
                "tool", "getRecurringPayments",
                "currency", cur,
                "confirmed_monthly_commitment", convertUsd(((Number) rec.get("confirmed_monthly_commitment")).doubleValue(), cur),
                "confirmed_annual_commitment", convertUsd(((Number) rec.get("confirmed_annual_commitment")).doubleValue(), cur),
                "upcoming_payments_count", ((List<?>) rec.get("upcoming_payments")).size(),
                "cost_increase_warnings", rec.get("cost_increase_warnings"),
                "redundancy_warnings", rec.get("redundancy_warnings")
        );
    }

    public BigDecimal convertUserInputToUsd(double userAmount, String currency) {
        return currencyConversionService.convertToUsd(
                BigDecimal.valueOf(userAmount).setScale(4, RoundingMode.HALF_UP), currency);
    }
}
