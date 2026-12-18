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
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class DigitalTwinAndResilienceService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final TransactionRepository transactionRepository;
    private final IncomeRepository incomeRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SavingsGoalRepository savingsGoalRepository;
    private final FinancialScenarioRepository financialScenarioRepository;
    private final FinancialResilienceHistoryRepository resilienceHistoryRepository;
    private final FinancialIntelligenceService intelligenceService;
    private final PythonMlClientService pythonMlClientService;

    @Autowired
    public DigitalTwinAndResilienceService(
            TransactionRepository transactionRepository,
            IncomeRepository incomeRepository,
            SubscriptionRepository subscriptionRepository,
            SavingsGoalRepository savingsGoalRepository,
            FinancialScenarioRepository financialScenarioRepository,
            FinancialResilienceHistoryRepository resilienceHistoryRepository,
            FinancialIntelligenceService intelligenceService,
            PythonMlClientService pythonMlClientService
    ) {
        this.transactionRepository = transactionRepository;
        this.incomeRepository = incomeRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.savingsGoalRepository = savingsGoalRepository;
        this.financialScenarioRepository = financialScenarioRepository;
        this.resilienceHistoryRepository = resilienceHistoryRepository;
        this.intelligenceService = intelligenceService;
        this.pythonMlClientService = pythonMlClientService;
    }

    // =====================================================================
    // MODULE 5 & 6: Personal Financial Digital Twin & What-If Simulator
    // =====================================================================

    public Map<String, Object> buildDigitalTwinSnapshot(String username) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Subscription> subs = subscriptionRepository.findByUsernameAndIsActiveTrue(username);
        List<SavingsGoal> goals = savingsGoalRepository.findByUsernameOrderByCreatedAtDesc(username);

        double totalIncomeAll = incomes.stream().mapToDouble(i -> i.getAmount().doubleValue()).sum();
        double totalExpenseAll = expenses.stream().mapToDouble(t -> t.getAmount().doubleValue()).sum();
        double currentBalance = totalIncomeAll - totalExpenseAll;

        FinancialIntelligenceService.IncomeEstimate incEst = intelligenceService.estimateMonthlyIncome(incomes);
        double monthlyIncome = incEst.amount().doubleValue();
        double recurringMonthly = FinancialIntelligenceService.sumNormalizedMonthlySubscriptions(subs).doubleValue();

        Map<String, Double> categoryMonthlySpend = computeCategoryMonthlyBaseline(expenses);
        double variableMonthlySpend = categoryMonthlySpend.values().stream().mapToDouble(Double::doubleValue).sum();
        double totalMonthlyOutflow = variableMonthlySpend + recurringMonthly;
        double monthlySavings = monthlyIncome - totalMonthlyOutflow;

        List<Map<String, Object>> goalSummaries = new ArrayList<>();
        for (SavingsGoal g : goals) {
            double rem = Math.max(0.0, g.getTargetAmount().doubleValue() - g.getCurrentAmount().doubleValue());
            Double estMonths = rem <= 0 ? 0.0 : (monthlySavings > 0.0 ? Math.ceil(rem / monthlySavings) : null);
            Map<String, Object> gm = new LinkedHashMap<>();
            gm.put("id", g.getId());
            gm.put("name", g.getName());
            gm.put("target_amount", round2(g.getTargetAmount().doubleValue()));
            gm.put("current_amount", round2(g.getCurrentAmount().doubleValue()));
            gm.put("remaining_amount", round2(rem));
            gm.put("priority", g.getPriority());
            gm.put("target_date", g.getTargetDate() != null ? g.getTargetDate().toString() : null);
            gm.put("estimated_months", estMonths);
            goalSummaries.add(gm);
        }

        List<Map<String, Object>> subSummaries = subs.stream().map(s -> {
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("id", s.getId());
            sm.put("name", s.getName());
            sm.put("category", s.getCategory());
            sm.put("monthly_equivalent", round2(FinancialIntelligenceService.normalizeMonthlySubscriptionCost(s).doubleValue()));
            sm.put("billing_cycle", s.getBillingCycle());
            sm.put("due_day", s.getDueDay());
            return sm;
        }).toList();

        Map<String, Object> twin = new LinkedHashMap<>();
        twin.put("username", username);
        twin.put("isolation_guarantee", "READ_ONLY_DIGITAL_TWIN_SIMULATION_LAYER");
        twin.put("current_balance", round2(currentBalance));
        twin.put("monthly_income", round2(monthlyIncome));
        twin.put("income_source_mode", incEst.sourceMode());
        twin.put("monthly_variable_expenses", round2(variableMonthlySpend));
        twin.put("monthly_recurring_commitments", round2(recurringMonthly));
        twin.put("monthly_total_expenses", round2(totalMonthlyOutflow));
        twin.put("monthly_savings", round2(monthlySavings));
        twin.put("savings_rate_pct", monthlyIncome > 0 ? round2((monthlySavings / monthlyIncome) * 100.0) : 0.0);
        twin.put("category_spending", categoryMonthlySpend);
        twin.put("subscriptions", subSummaries);
        twin.put("savings_goals", goalSummaries);
        twin.put("baseline_12month_projection", project12Months(currentBalance, monthlyIncome, totalMonthlyOutflow, 0.0, 1));
        return twin;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> simulateDigitalTwin(String username, Map<String, Object> params) {
        Map<String, Object> twin = buildDigitalTwinSnapshot(username);

        double currentBalance = ((Number) twin.get("current_balance")).doubleValue();
        double baseIncome = ((Number) twin.get("monthly_income")).doubleValue();
        double baseRecurring = ((Number) twin.get("monthly_recurring_commitments")).doubleValue();
        Map<String, Double> baseCats = new LinkedHashMap<>((Map<String, Double>) twin.get("category_spending"));
        double baseMonthlyOutflow = ((Number) twin.get("monthly_total_expenses")).doubleValue();
        double baseMonthlySavings = baseIncome - baseMonthlyOutflow;

        double incomeDelta = toDouble(params.get("income_delta"));
        double rentDelta = toDouble(params.get("rent_delta"));
        double extraSavings = toDouble(params.get("extra_monthly_savings"));
        double recurringDelta = toDouble(params.get("recurring_delta"));
        double oneOffAmount = Math.max(0.0, toDouble(params.get("one_off_purchase_amount")));
        int oneOffMonth = Math.max(1, Math.min(12, (int) toDouble(params.getOrDefault("one_off_purchase_month", 1))));
        int horizonMonths = Math.max(3, Math.min(60, (int) toDouble(params.getOrDefault("horizon_months", 12))));

        // Stopped subscriptions by ID
        List<Long> stopSubIds = new ArrayList<>();
        if (params.get("stop_subscription_ids") instanceof List<?> rawIds) {
            for (Object idObj : rawIds) {
                if (idObj instanceof Number n) stopSubIds.add(n.longValue());
            }
        }
        double stoppedSubSavings = 0.0;
        for (Map<String, Object> s : (List<Map<String, Object>>) twin.get("subscriptions")) {
            Long sid = ((Number) s.get("id")).longValue();
            if (stopSubIds.contains(sid)) {
                stoppedSubSavings += ((Number) s.get("monthly_equivalent")).doubleValue();
            }
        }

        // Category percentage adjustments e.g. {"Food & Dining": -15} (meaning -15%)
        Map<String, Double> simCats = new LinkedHashMap<>(baseCats);
        if (params.get("category_pct_adjustments") instanceof Map<?, ?> pctMap) {
            for (Map.Entry<?, ?> e : pctMap.entrySet()) {
                String cat = String.valueOf(e.getKey());
                double pct = toDouble(e.getValue());
                double cur = simCats.getOrDefault(cat, 0.0);
                simCats.put(cat, Math.max(0.0, cur * (1.0 + pct / 100.0)));
            }
        }
        // Absolute category deltas e.g. {"Utilities & Bills": 2000}
        if (params.get("category_abs_adjustments") instanceof Map<?, ?> absMap) {
            for (Map.Entry<?, ?> e : absMap.entrySet()) {
                String cat = String.valueOf(e.getKey());
                double delta = toDouble(e.getValue());
                double cur = simCats.getOrDefault(cat, 0.0);
                simCats.put(cat, Math.max(0.0, cur + delta));
            }
        }
        if (Math.abs(rentDelta) > 1e-6) {
            double curUtil = simCats.getOrDefault("Utilities & Bills", 0.0);
            simCats.put("Utilities & Bills", Math.max(0.0, curUtil + rentDelta));
        }

        double simIncome = Math.max(0.0, baseIncome + incomeDelta);
        double simVariableOutflow = simCats.values().stream().mapToDouble(Double::doubleValue).sum();
        double simRecurring = Math.max(0.0, baseRecurring - stoppedSubSavings + recurringDelta);
        double simMonthlyOutflow = simVariableOutflow + simRecurring;
        double simMonthlySavings = simIncome - simMonthlyOutflow + extraSavings;

        List<Map<String, Object>> baselineProj = projectNMonths(currentBalance, baseIncome, baseMonthlyOutflow, 0.0, 1, horizonMonths);
        List<Map<String, Object>> simProj = projectNMonths(currentBalance, simIncome, simMonthlyOutflow, oneOffAmount, oneOffMonth, horizonMonths);

        double baseEndBal = ((Number) baselineProj.get(baselineProj.size() - 1).get("ending_balance")).doubleValue();
        double simEndBal = ((Number) simProj.get(simProj.size() - 1).get("ending_balance")).doubleValue();

        // Goal completion impact comparison
        List<Map<String, Object>> goalComparisons = new ArrayList<>();
        for (Map<String, Object> g : (List<Map<String, Object>>) twin.get("savings_goals")) {
            double rem = ((Number) g.get("remaining_amount")).doubleValue();
            Double baseMonths = rem <= 0 ? 0.0 : (baseMonthlySavings > 0 ? Math.ceil(rem / baseMonthlySavings) : null);
            Double simMonths = rem <= 0 ? 0.0 : (simMonthlySavings > 0 ? Math.ceil(rem / simMonthlySavings) : null);
            Double monthsDelta = (baseMonths != null && simMonths != null) ? (baseMonths - simMonths) : null;
            Map<String, Object> gc = new LinkedHashMap<>();
            gc.put("goal_id", g.get("id"));
            gc.put("goal_name", g.get("name"));
            gc.put("baseline_months", baseMonths);
            gc.put("simulated_months", simMonths);
            gc.put("months_earlier", monthsDelta);
            goalComparisons.add(gc);
        }

        // Potential risks in simulated scenario
        List<String> simulatedRisks = new ArrayList<>();
        if (simMonthlySavings < 0) {
            simulatedRisks.add("Simulated monthly expenses exceed simulated monthly income (monthly deficit).");
        }
        boolean turnsNegative = simProj.stream().anyMatch(p -> ((Number) p.get("ending_balance")).doubleValue() < 0);
        if (turnsNegative) {
            simulatedRisks.add("Projected balance turns negative within the simulation horizon.");
        }
        if (simIncome > 0 && (simRecurring / simIncome) > 0.35) {
            simulatedRisks.add("Fixed recurring commitments exceed 35% of simulated monthly income.");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("isolation_guarantee", "SIMULATED_ONLY_NO_DB_TRANSACTIONS_MODIFIED");
        result.put("horizon_months", horizonMonths);
        result.put("parameters", params);
        result.put("baseline", Map.of(
                "monthly_income", round2(baseIncome),
                "monthly_expenses", round2(baseMonthlyOutflow),
                "monthly_savings", round2(baseMonthlySavings),
                "ending_balance", round2(baseEndBal),
                "category_spending", baseCats,
                "projection", baselineProj
        ));
        result.put("simulated", Map.of(
                "monthly_income", round2(simIncome),
                "monthly_expenses", round2(simMonthlyOutflow),
                "monthly_savings", round2(simMonthlySavings),
                "ending_balance", round2(simEndBal),
                "category_spending", simCats,
                "projection", simProj
        ));
        result.put("delta", Map.of(
                "monthly_income_diff", round2(simIncome - baseIncome),
                "monthly_expense_diff", round2(simMonthlyOutflow - baseMonthlyOutflow),
                "monthly_savings_diff", round2(simMonthlySavings - baseMonthlySavings),
                "horizon_balance_diff", round2(simEndBal - baseEndBal)
        ));
        result.put("goal_completion_comparison", goalComparisons);
        result.put("potential_risks", simulatedRisks);
        return result;
    }

    public FinancialScenario saveScenario(String username, String name, String description, Map<String, Object> params) {
        if (name == null || name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Scenario name is required");
        }
        Map<String, Object> simResult = simulateDigitalTwin(username, params);
        try {
            FinancialScenario fs = new FinancialScenario();
            fs.setUsername(username);
            fs.setName(name.trim());
            fs.setDescription(description != null ? description.trim() : null);
            fs.setParametersJson(OBJECT_MAPPER.writeValueAsString(params));
            fs.setResultsJson(OBJECT_MAPPER.writeValueAsString(simResult));
            return financialScenarioRepository.save(fs);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to serialize scenario");
        }
    }

    public List<FinancialScenario> listScenarios(String username) {
        return financialScenarioRepository.findByUsernameOrderByCreatedAtDesc(username);
    }

    public void deleteScenario(String username, Long id) {
        FinancialScenario fs = financialScenarioRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scenario not found"));
        if (!fs.getUsername().equals(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden");
        }
        financialScenarioRepository.delete(fs);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> compareSavedScenarios(String username, List<Long> scenarioIds) {
        List<FinancialScenario> all = financialScenarioRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<FinancialScenario> selected = (scenarioIds == null || scenarioIds.isEmpty())
                ? all.stream().limit(4).toList()
                : all.stream().filter(s -> scenarioIds.contains(s.getId())).toList();

        List<Map<String, Object>> comparisons = new ArrayList<>();
        for (FinancialScenario fs : selected) {
            try {
                Map<String, Object> parsed = OBJECT_MAPPER.readValue(fs.getResultsJson(), Map.class);
                Map<String, Object> sim = (Map<String, Object>) parsed.get("simulated");
                Map<String, Object> delta = (Map<String, Object>) parsed.get("delta");
                comparisons.add(Map.of(
                        "id", fs.getId(),
                        "name", fs.getName(),
                        "description", fs.getDescription() != null ? fs.getDescription() : "",
                        "created_at", fs.getCreatedAt().toString(),
                        "simulated_monthly_savings", sim.get("monthly_savings"),
                        "simulated_ending_balance", sim.get("ending_balance"),
                        "horizon_balance_diff", delta.get("horizon_balance_diff")
                ));
            } catch (Exception ignored) {
            }
        }
        return Map.of("scenarios", comparisons, "count", comparisons.size());
    }

    // =====================================================================
    // MODULE 8: Financial Resilience Score (0 - 100)
    // =====================================================================

    public Map<String, Object> calculateResilienceScore(String username, Double monthlyDebtPayment) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Subscription> subs = subscriptionRepository.findByUsernameAndIsActiveTrue(username);

        double totalIncome = incomes.stream().mapToDouble(i -> i.getAmount().doubleValue()).sum();
        double totalExpenses = expenses.stream().mapToDouble(t -> t.getAmount().doubleValue()).sum();
        double currentBalance = totalIncome - totalExpenses;

        FinancialIntelligenceService.IncomeEstimate incEst = intelligenceService.estimateMonthlyIncome(incomes);
        double monthlyIncome = incEst.amount().doubleValue();
        double recurringMonthly = FinancialIntelligenceService.sumNormalizedMonthlySubscriptions(subs).doubleValue();

        YearMonth currentYM = YearMonth.now();
        Map<YearMonth, Double> monthlyExpensesMap = new TreeMap<>();
        Map<YearMonth, Double> monthlyIncomesMap = new TreeMap<>();
        for (int i = 5; i >= 0; i--) {
            YearMonth ym = currentYM.minusMonths(i);
            monthlyExpensesMap.put(ym, 0.0);
            monthlyIncomesMap.put(ym, 0.0);
        }
        for (Transaction t : expenses) {
            if (t.getCreatedAt() != null) {
                YearMonth ym = YearMonth.from(t.getCreatedAt());
                if (monthlyExpensesMap.containsKey(ym)) monthlyExpensesMap.merge(ym, t.getAmount().doubleValue(), Double::sum);
            }
        }
        for (Income inc : incomes) {
            if (inc.getCreatedAt() != null) {
                YearMonth ym = YearMonth.from(inc.getCreatedAt());
                if (monthlyIncomesMap.containsKey(ym)) monthlyIncomesMap.merge(ym, inc.getAmount().doubleValue(), Double::sum);
            }
        }

        double currentMonthExpenses = monthlyExpensesMap.getOrDefault(currentYM, 0.0);
        double baselineMonthlyBurn = Math.max(1.0,
                Math.max(currentMonthExpenses, averagePositive(monthlyExpensesMap.values())) + recurringMonthly);

        // Factor 1: Savings Rate (max 25 pts) -> 25 pts at >= 30%, scaled linearly below
        double savingsRatePct = monthlyIncome > 0 ? ((monthlyIncome - currentMonthExpenses) / monthlyIncome) * 100.0 : 0.0;
        double f1Savings = monthlyIncome <= 0 ? 5.0 : clamp(0.0, 25.0, (savingsRatePct / 30.0) * 25.0);

        // Factor 2: Emergency Reserve Runway (max 25 pts) -> 25 pts at >= 6 months
        double reserveMonths = currentBalance > 0 ? (currentBalance / baselineMonthlyBurn) : 0.0;
        double f2Reserve = clamp(0.0, 25.0, (reserveMonths / 6.0) * 25.0);

        // Factor 3: Income Stability (max 15 pts) -> 15 * (1 - min(1, CV)) on active months; neutral 8 pts if < 2 active months
        List<Double> activeIncomes = monthlyIncomesMap.values().stream().filter(v -> v > 0).toList();
        double f3IncomeStab;
        String incomeStabNote;
        if (activeIncomes.size() >= 2) {
            double cv = coefficientOfVariation(activeIncomes);
            f3IncomeStab = clamp(0.0, 15.0, 15.0 * (1.0 - Math.min(1.0, cv)));
            incomeStabNote = String.format(Locale.US, "Coefficient of variation %.2f across %d active month(s).", cv, activeIncomes.size());
        } else {
            f3IncomeStab = activeIncomes.isEmpty() ? 3.0 : 9.0;
            incomeStabNote = "Limited multi-month income history; assigned neutral baseline pending more months.";
        }

        // Factor 4: Expense Volatility (max 15 pts)
        List<Double> activeExps = monthlyExpensesMap.values().stream().filter(v -> v > 0).toList();
        double f4ExpVol;
        String expVolNote;
        if (activeExps.size() >= 2) {
            double cv = coefficientOfVariation(activeExps);
            f4ExpVol = clamp(0.0, 15.0, 15.0 * (1.0 - Math.min(1.0, cv)));
            expVolNote = String.format(Locale.US, "Spending CV %.2f across %d active month(s).", cv, activeExps.size());
        } else {
            f4ExpVol = activeExps.isEmpty() ? 8.0 : 10.0;
            expVolNote = "Insufficient multi-month expense history for full volatility measurement.";
        }

        // Factor 5: Recurring Commitments Ratio (max 10 pts) -> 10 pts at <= 15% of income, 0 at >= 60%
        double commitRatio = monthlyIncome > 0 ? (recurringMonthly / monthlyIncome) : (recurringMonthly > 0 ? 1.0 : 0.0);
        double f5Commit = clamp(0.0, 10.0, 10.0 * (1.0 - Math.max(0.0, commitRatio - 0.15) / 0.45));

        // Factor 6: Cash-Flow Stability (max 10 pts) -> fraction of active months with positive net surplus
        int positiveMonths = 0;
        int activeMonths = 0;
        for (YearMonth ym : monthlyExpensesMap.keySet()) {
            double mInc = monthlyIncomesMap.getOrDefault(ym, 0.0);
            double mExp = monthlyExpensesMap.getOrDefault(ym, 0.0);
            if (mInc > 0 || mExp > 0) {
                activeMonths++;
                if (mInc >= mExp) positiveMonths++;
            }
        }
        double f6CashFlow = activeMonths > 0 ? 10.0 * ((double) positiveMonths / activeMonths) : 5.0;

        double rawTotal = f1Savings + f2Reserve + f3IncomeStab + f4ExpVol + f5Commit + f6CashFlow;

        // Optional Debt Burden adjustment ONLY when user supplies debt data
        boolean debtIncluded = monthlyDebtPayment != null && monthlyDebtPayment >= 0;
        double debtRatioPct = 0.0;
        double debtAdjustment = 0.0;
        if (debtIncluded && monthlyIncome > 0) {
            debtRatioPct = (monthlyDebtPayment / monthlyIncome) * 100.0;
            if (debtRatioPct > 35.0) {
                debtAdjustment = -Math.min(15.0, (debtRatioPct - 35.0) * 0.4);
            }
        }

        double totalScore = round2(clamp(0.0, 100.0, rawTotal + debtAdjustment));
        String grade = totalScore >= 75 ? "RESILIENT" : (totalScore >= 50 ? "MODERATE" : (totalScore >= 30 ? "VULNERABLE" : "FRAGILE"));

        List<Map<String, Object>> factors = List.of(
                factor("Savings Rate", f1Savings, 25.0, String.format(Locale.US, "Monthly savings rate is %.1f%% (full 25 pts at >=30%%).", savingsRatePct)),
                factor("Emergency Reserve", f2Reserve, 25.0, String.format(Locale.US, "Current reserve covers %.1f months of expenses (full 25 pts at >=6 months).", reserveMonths)),
                factor("Income Stability", f3IncomeStab, 15.0, incomeStabNote),
                factor("Expense Volatility", f4ExpVol, 15.0, expVolNote),
                factor("Recurring Commitments", f5Commit, 10.0, String.format(Locale.US, "Recurring bills are %.1f%% of monthly income.", commitRatio * 100.0)),
                factor("Cash-Flow Consistency", f6CashFlow, 10.0, String.format(Locale.US, "%d of %d active month(s) ended with positive cash flow.", positiveMonths, Math.max(1, activeMonths)))
        );

        List<String> weakAreas = new ArrayList<>();
        List<String> recommendations = new ArrayList<>();
        for (Map<String, Object> f : factors) {
            double sc = ((Number) f.get("score")).doubleValue();
            double mx = ((Number) f.get("max_score")).doubleValue();
            if (sc / mx < 0.55) {
                String fname = String.valueOf(f.get("factor"));
                weakAreas.add(fname);
                if ("Savings Rate".equals(fname)) recommendations.add("Increase monthly savings toward 20-30% by trimming top discretionary categories.");
                else if ("Emergency Reserve".equals(fname)) recommendations.add("Build liquid reserves toward at least 3-6 months of baseline expenses.");
                else if ("Recurring Commitments".equals(fname)) recommendations.add("Audit active subscriptions to keep fixed commitments under 25% of income.");
                else if ("Expense Volatility".equals(fname)) recommendations.add("Smooth irregular large purchases using monthly sinking funds.");
                else if ("Cash-Flow Consistency".equals(fname)) recommendations.add("Prevent deficit months by capping mid-month discretionary outflows.");
            }
        }
        if (debtIncluded && debtRatioPct > 35.0) {
            weakAreas.add("Debt Burden");
            recommendations.add(String.format(Locale.US, "Debt-to-income ratio is %.1f%%; prioritize paying down high-interest debt below 35%%.", debtRatioPct));
        }

        // Persist snapshot
        FinancialResilienceHistory snap = new FinancialResilienceHistory();
        snap.setUsername(username);
        snap.setTotalScore(totalScore);
        snap.setGrade(grade);
        snap.setSavingsRateScore(round2(f1Savings));
        snap.setEmergencyReserveScore(round2(f2Reserve));
        snap.setIncomeStabilityScore(round2(f3IncomeStab));
        snap.setExpenseVolatilityScore(round2(f4ExpVol));
        snap.setCommitmentRatioScore(round2(f5Commit));
        snap.setCashFlowStabilityScore(round2(f6CashFlow));
        snap.setDebtBurdenIncluded(debtIncluded);
        resilienceHistoryRepository.save(snap);

        List<Map<String, Object>> history = resilienceHistoryRepository
                .findByUsernameOrderByRecordedAtDesc(username)
                .stream()
                .limit(12)
                .map(h -> {
                    Map<String, Object> hm = new LinkedHashMap<>();
                    hm.put("score", h.getTotalScore());
                    hm.put("grade", h.getGrade());
                    hm.put("recorded_at", h.getRecordedAt().toString());
                    return hm;
                }).toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("total_score", totalScore);
        res.put("grade", grade);
        res.put("factors", factors);
        res.put("weak_areas", weakAreas);
        res.put("recommendations", recommendations);
        res.put("debt_burden_status", debtIncluded ? String.format(Locale.US, "INCLUDED (%.1f%% DTI, %.1f pt adj)", debtRatioPct, debtAdjustment) : "NOT_PROVIDED_EXCLUDED");
        res.put("history", history);
        res.put("formula_documentation",
                "Score = SavingsRate(25) + EmergencyReserve(25) + IncomeStability(15) + ExpenseVolatility(15) + RecurringCommitments(10) + CashFlowConsistency(10) [+ optional DebtBurden penalty if provided].");
        res.put("disclaimer",
                "Educational personal financial resilience indicator only — NOT a credit score, credit bureau rating, or professionally certified financial audit.");
        return res;
    }

    // =====================================================================
    // MODULE 9: Counterfactual Savings Optimization
    // =====================================================================

    public Map<String, Object> computeGoalCounterfactuals(String username, Long goalId, Double customTargetAmount, Integer customTargetMonths) {
        List<Transaction> expenses = transactionRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Income> incomes = incomeRepository.findByUsernameOrderByCreatedAtDesc(username);
        List<Subscription> subs = subscriptionRepository.findByUsernameAndIsActiveTrue(username);

        double remainingAmount;
        int targetMonths;
        String goalName;

        if (goalId != null) {
            SavingsGoal goal = savingsGoalRepository.findById(goalId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Savings goal not found"));
            if (!goal.getUsername().equals(username)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden");
            }
            goalName = goal.getName();
            remainingAmount = Math.max(0.0, goal.getTargetAmount().doubleValue() - goal.getCurrentAmount().doubleValue());
            if (customTargetMonths != null && customTargetMonths > 0) {
                targetMonths = customTargetMonths;
            } else if (goal.getTargetDate() != null && goal.getTargetDate().isAfter(LocalDate.now())) {
                targetMonths = (int) Math.max(1, ChronoUnit.MONTHS.between(YearMonth.now(), YearMonth.from(goal.getTargetDate())));
            } else {
                targetMonths = 6;
            }
        } else {
            goalName = "Custom Savings Target";
            remainingAmount = customTargetAmount != null && customTargetAmount > 0 ? customTargetAmount : 500.0;
            targetMonths = customTargetMonths != null && customTargetMonths > 0 ? customTargetMonths : 6;
        }

        FinancialIntelligenceService.IncomeEstimate incEst = intelligenceService.estimateMonthlyIncome(incomes);
        double monthlyIncome = incEst.amount().doubleValue();
        double recurring = FinancialIntelligenceService.sumNormalizedMonthlySubscriptions(subs).doubleValue();
        Map<String, Double> catSpend = computeCategoryMonthlyBaseline(expenses);

        Map<String, Object> pyReq = new LinkedHashMap<>();
        pyReq.put("category_monthly_spend", catSpend);
        pyReq.put("monthly_income", monthlyIncome);
        pyReq.put("recurring_commitments", recurring);
        pyReq.put("remaining_goal_amount", remainingAmount);
        pyReq.put("target_months", targetMonths);

        Map<String, Object> plan = pythonMlClientService.postJson("/api/ml/counterfactual/optimize", pyReq)
                .orElseGet(() -> fallbackJavaCounterfactual(catSpend, monthlyIncome, recurring, remainingAmount, targetMonths));

        plan.put("goal_id", goalId);
        plan.put("goal_name", goalName);
        plan.put("remaining_amount", round2(remainingAmount));
        plan.put("monthly_income", round2(monthlyIncome));
        return plan;
    }

    private Map<String, Object> fallbackJavaCounterfactual(
            Map<String, Double> catSpend,
            double monthlyIncome,
            double recurring,
            double remaining,
            int targetMonths
    ) {
        double totalSpend = catSpend.values().stream().mapToDouble(Double::doubleValue).sum() + recurring;
        double currentSavings = monthlyIncome - totalSpend;
        double requiredMonthly = remaining / Math.max(1, targetMonths);
        double gap = Math.max(0.0, requiredMonthly - currentSavings);

        Map<String, Double> caps = Map.of(
                "Entertainment", 0.65,
                "Shopping & Tech", 0.55,
                "Food & Dining", 0.40,
                "Subscriptions", 0.60,
                "Transportation", 0.30,
                "Utilities & Bills", 0.12,
                "Healthcare", 0.05,
                "Insurance", 0.00
        );
        List<String> order = List.of("Entertainment", "Shopping & Tech", "Subscriptions", "Uncategorized", "Food & Dining", "Transportation", "Investments", "Utilities & Bills");

        List<Map<String, Object>> cuts = new ArrayList<>();
        double remGap = gap;
        double totalCut = 0.0;
        for (String cat : order) {
            if (remGap <= 0.5) break;
            double spend = catSpend.getOrDefault(cat, 0.0);
            double maxCut = spend * caps.getOrDefault(cat, 0.25);
            if (maxCut < 0.5) continue;
            double take = Math.min(maxCut, remGap);
            remGap -= take;
            totalCut += take;
            cuts.add(Map.of(
                    "category", cat,
                    "current_monthly_spend", round2(spend),
                    "suggested_monthly_cut", round2(take),
                    "new_monthly_spend", round2(spend - take),
                    "reduction_pct", round2((take / Math.max(1e-6, spend)) * 100.0)
            ));
        }
        double simSavings = currentSavings + totalCut;
        boolean feasible = (gap <= 0.5) || (simSavings + 0.5 >= requiredMonthly);
        Integer cfMonths = simSavings > 0 ? (int) Math.ceil(remaining / simSavings) : null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", feasible ? (gap <= 0.5 ? "ON_TRACK" : "FEASIBLE") : "PARTIALLY_FEASIBLE_EXTEND_TIMELINE");
        out.put("feasible", feasible);
        out.put("required_monthly_savings", round2(requiredMonthly));
        out.put("current_monthly_savings", round2(currentSavings));
        out.put("monthly_gap", round2(gap));
        out.put("target_months", targetMonths);
        out.put("recommended_cuts", cuts);
        out.put("total_monthly_reduction", round2(totalCut));
        out.put("simulated_monthly_savings", round2(simSavings));
        out.put("counterfactual_completion_months", cfMonths);
        out.put("counterfactual_summary", cuts.isEmpty()
                ? "Current surplus already meets target or no discretionary cuts available."
                : String.format(Locale.US, "Reducing spending by %.2f/mo raises monthly savings to %.2f/mo.", totalCut, simSavings));
        out.put("alternative_options", List.of());
        return out;
    }

    // =====================================================================
    // Shared helpers
    // =====================================================================

    private Map<String, Double> computeCategoryMonthlyBaseline(List<Transaction> expenses) {
        if (expenses == null || expenses.isEmpty()) return new LinkedHashMap<>();
        YearMonth currentYM = YearMonth.now();
        // Average over active months (up to last 6)
        Map<String, Double> sums = new LinkedHashMap<>();
        Set<YearMonth> activeMonths = new HashSet<>();
        for (Transaction t : expenses) {
            if (t.getCreatedAt() == null) continue;
            YearMonth ym = YearMonth.from(t.getCreatedAt());
            if (!ym.isBefore(currentYM.minusMonths(5)) && !ym.isAfter(currentYM)) {
                activeMonths.add(ym);
                String cat = t.getCategory() != null ? t.getCategory() : "Uncategorized";
                sums.merge(cat, t.getAmount().doubleValue(), Double::sum);
            }
        }
        int divisor = Math.max(1, activeMonths.size());
        Map<String, Double> avg = new LinkedHashMap<>();
        sums.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                .forEach(e -> avg.put(e.getKey(), round2(e.getValue() / divisor)));
        return avg;
    }

    private List<Map<String, Object>> project12Months(double startBalance, double monthlyIncome, double monthlyOutflow, double oneOff, int oneOffMonth) {
        return projectNMonths(startBalance, monthlyIncome, monthlyOutflow, oneOff, oneOffMonth, 12);
    }

    private List<Map<String, Object>> projectNMonths(double startBalance, double monthlyIncome, double monthlyOutflow, double oneOff, int oneOffMonth, int horizon) {
        List<Map<String, Object>> list = new ArrayList<>();
        double running = startBalance;
        YearMonth ym = YearMonth.now();
        for (int m = 1; m <= horizon; m++) {
            double extra = (m == oneOffMonth) ? oneOff : 0.0;
            double net = monthlyIncome - monthlyOutflow - extra;
            double end = running + net;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("month_index", m);
            row.put("month", ym.plusMonths(m).toString());
            row.put("starting_balance", round2(running));
            row.put("income", round2(monthlyIncome));
            row.put("expenses", round2(monthlyOutflow + extra));
            row.put("net_savings", round2(net));
            row.put("ending_balance", round2(end));
            list.add(row);
            running = end;
        }
        return list;
    }

    private double averagePositive(Collection<Double> vals) {
        double[] pos = vals.stream().filter(v -> v > 0).mapToDouble(Double::doubleValue).toArray();
        if (pos.length == 0) return 0.0;
        return Arrays.stream(pos).average().orElse(0.0);
    }

    private double coefficientOfVariation(List<Double> vals) {
        double mean = vals.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        if (mean <= 1e-6) return 1.0;
        double var = vals.stream().mapToDouble(v -> Math.pow(v - mean, 2)).average().orElse(0.0);
        return Math.sqrt(var) / mean;
    }

    private double clamp(double min, double max, double val) {
        return Math.max(min, Math.min(max, val));
    }

    private double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s) {
            try { return Double.parseDouble(s); } catch (Exception ignored) {}
        }
        return 0.0;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private Map<String, Object> factor(String name, double score, double maxScore, String explanation) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("factor", name);
        m.put("score", round2(score));
        m.put("max_score", round2(maxScore));
        m.put("pct", round2((score / Math.max(1.0, maxScore)) * 100.0));
        m.put("explanation", explanation);
        return m;
    }
}
