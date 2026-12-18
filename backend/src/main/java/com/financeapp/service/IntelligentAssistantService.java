package com.financeapp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Module 13: Context-Aware Intelligent Gemini Financial Assistant.
 * Routes user questions to verified backend tools, passes strictly anonymized
 * tool outputs to Gemini (never inventing numbers or leaking PII), and provides
 * an honest deterministic fallback when Gemini API is unavailable.
 */
@Service
public class IntelligentAssistantService {

    private static final Pattern AMOUNT_PATTERN = Pattern.compile("(?:₹|\\$|€|£|inr|usd|rs\\.?\\s*)?([\\d,]+(?:\\.\\d{1,2})?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PCT_PATTERN = Pattern.compile("(\\d{1,2})\\s*%");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final FinancialToolsService toolsService;
    private final DigitalTwinAndResilienceService digitalTwinService;
    private final CurrencyConversionService currencyConversionService;
    private final LlmService llmService;

    @Autowired
    public IntelligentAssistantService(
            FinancialToolsService toolsService,
            DigitalTwinAndResilienceService digitalTwinService,
            CurrencyConversionService currencyConversionService,
            LlmService llmService
    ) {
        this.toolsService = toolsService;
        this.digitalTwinService = digitalTwinService;
        this.currencyConversionService = currencyConversionService;
        this.llmService = llmService;
    }

    public Map<String, Object> answerQuestion(String username, String question) {
        String q = question != null ? question.trim() : "";
        String lower = q.toLowerCase(Locale.ROOT);
        String currency = toolsService.getPreferredCurrency(username);
        String symbol = currencyConversionService.getCurrencySymbol(currency);

        List<String> toolsInvoked = new ArrayList<>();
        Map<String, Object> verifiedResults = new LinkedHashMap<>();

        // Always ground core income/expenses/savings
        verifiedResults.put("monthly_income", toolsService.getMonthlyIncome(username));
        toolsInvoked.add("getMonthlyIncome");

        verifiedResults.put("monthly_expenses", toolsService.getMonthlyExpenses(username));
        toolsInvoked.add("getMonthlyExpenses");

        verifiedResults.put("savings_summary", toolsService.getSavingsSummary(username));
        toolsInvoked.add("getSavingsSummary");

        if (lower.contains("category") || lower.contains("spend") || lower.contains("where") || lower.contains("highest") || lower.contains("reduce")) {
            verifiedResults.put("category_expenses", toolsService.getCategoryWiseExpenses(username));
            toolsInvoked.add("getCategoryWiseExpenses");
        }

        if (lower.contains("next month") || lower.contains("forecast") || lower.contains("predict") || lower.contains("increase") || lower.contains("future")) {
            verifiedResults.put("expense_forecast", toolsService.getExpenseForecast(username));
            toolsInvoked.add("getExpenseForecast");
        }

        if (lower.contains("risk") || lower.contains("unusual") || lower.contains("anomal") || lower.contains("warning") || lower.contains("crisis")) {
            verifiedResults.put("anomaly_and_risk_alerts", toolsService.getAnomalyAlerts(username));
            toolsInvoked.add("getAnomalyAlerts");
        }

        if (lower.contains("resilience") || lower.contains("health") || lower.contains("score")) {
            verifiedResults.put("resilience_score", toolsService.getFinancialResilienceScore(username));
            toolsInvoked.add("getFinancialResilienceScore");
        }

        if (lower.contains("goal") || lower.contains("target") || (lower.contains("save") && extractFirstAmount(q) != null)) {
            verifiedResults.put("savings_goals", toolsService.getSavingsGoalProgress(username));
            toolsInvoked.add("getSavingsGoalProgress");
            Double targetAmt = extractFirstAmount(q);
            if (lower.contains("save") && targetAmt != null) {
                double usdTarget = toolsService.convertUserInputToUsd(targetAmt, currency).doubleValue();
                verifiedResults.put("counterfactual_savings_plan",
                        digitalTwinService.computeGoalCounterfactuals(username, null, usdTarget, 6));
                toolsInvoked.add("computeGoalCounterfactuals");
            }
        }

        if (lower.contains("subscription") || lower.contains("recurring") || lower.contains("bill")) {
            verifiedResults.put("recurring_payments", toolsService.getRecurringPayments(username));
            toolsInvoked.add("getRecurringPayments");
        }

        // Scenario simulation triggers: "afford X", "what if I reduce X by Y%", "buy X"
        Map<String, Object> simParams = buildSimulationParamsFromQuestion(lower, q, currency);
        if (!simParams.isEmpty()) {
            verifiedResults.put("scenario_simulation", toolsService.simulateFinancialScenario(username, simParams));
            toolsInvoked.add("simulateFinancialScenario");
        }

        // Ensure at least category + resilience + forecast are included for broad advisory questions
        if (lower.contains("improve") || lower.contains("advice") || lower.contains("should i do") || toolsInvoked.size() <= 3) {
            if (!verifiedResults.containsKey("category_expenses")) {
                verifiedResults.put("category_expenses", toolsService.getCategoryWiseExpenses(username));
                toolsInvoked.add("getCategoryWiseExpenses");
            }
            if (!verifiedResults.containsKey("resilience_score")) {
                verifiedResults.put("resilience_score", toolsService.getFinancialResilienceScore(username));
                toolsInvoked.add("getFinancialResilienceScore");
            }
        }

        String systemPrompt = String.format(
                "You are an Explainable Personal Financial Intelligence Assistant. " +
                "All financial figures in the JSON payload come from verified backend calculations in %s (%s). " +
                "CRITICAL RULES: " +
                "1. NEVER invent, guess, or alter any financial figure — quote only the exact numbers in the verified tool outputs. " +
                "2. Always format currency amounts with %s. " +
                "3. Clearly explain why (citing category drivers, forecast trends, risks, or simulation deltas) and end with a concise actionable recommendation. " +
                "4. Note briefly that this is data-driven decision support, not regulated professional financial advice.",
                currency, symbol, symbol
        );

        String payloadJson;
        try {
            Map<String, Object> anonymizedPayload = new LinkedHashMap<>();
            anonymizedPayload.put("user_question", q);
            anonymizedPayload.put("currency_code", currency);
            anonymizedPayload.put("currency_symbol", symbol);
            anonymizedPayload.put("verified_tool_results", verifiedResults);
            payloadJson = OBJECT_MAPPER.writeValueAsString(anonymizedPayload);
        } catch (Exception e) {
            payloadJson = "{}";
        }

        boolean geminiUsed = false;
        String narrative;
        if (llmService != null && llmService.isApiKeyConfigured()) {
            String rawReply = llmService.generateCompletion(systemPrompt, payloadJson);
            if (rawReply != null && !rawReply.startsWith("⚠️")) {
                narrative = rawReply;
                geminiUsed = true;
            } else {
                narrative = buildDeterministicVerifiedAnswer(q, symbol, verifiedResults, rawReply);
            }
        } else {
            narrative = buildDeterministicVerifiedAnswer(q, symbol, verifiedResults, "Gemini API key is not configured.");
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("question", q);
        response.put("currency", currency);
        response.put("currency_symbol", symbol);
        response.put("gemini_active", geminiUsed);
        response.put("tools_invoked", toolsInvoked);
        response.put("verified_tool_results", verifiedResults);
        response.put("answer", narrative);
        response.put("privacy_note", "No PII (username, email, or account identifiers) was transmitted to the external AI provider.");
        return response;
    }

    private Map<String, Object> buildSimulationParamsFromQuestion(String lower, String rawQ, String currency) {
        Map<String, Object> params = new LinkedHashMap<>();
        // Match "reduce <category> by X%"
        Matcher pctMatcher = PCT_PATTERN.matcher(lower);
        if (pctMatcher.find() && (lower.contains("reduce") || lower.contains("cut") || lower.contains("what if"))) {
            double pct = Double.parseDouble(pctMatcher.group(1));
            Map<String, Double> adj = new LinkedHashMap<>();
            if (lower.contains("food") || lower.contains("dining")) adj.put("Food & Dining", -pct);
            else if (lower.contains("shop")) adj.put("Shopping & Tech", -pct);
            else if (lower.contains("entertain") || lower.contains("movie")) adj.put("Entertainment", -pct);
            else if (lower.contains("travel") || lower.contains("transport")) adj.put("Transportation", -pct);
            else adj.put("Shopping & Tech", -pct);
            params.put("category_pct_adjustments", adj);
            params.put("horizon_months", 12);
        }

        // Match "afford X" or "purchase X" or "buy X"
        if (lower.contains("afford") || lower.contains("purchase") || lower.contains("buy")) {
            Double amt = extractFirstAmount(rawQ);
            if (amt != null && amt > 0) {
                double usdAmt = toolsService.convertUserInputToUsd(amt, currency).doubleValue();
                params.put("one_off_purchase_amount", usdAmt);
                params.put("one_off_purchase_month", 1);
                params.put("horizon_months", 6);
            }
        }
        return params;
    }

    private Double extractFirstAmount(String text) {
        if (text == null) return null;
        Matcher m = AMOUNT_PATTERN.matcher(text);
        while (m.find()) {
            String raw = m.group(1).replace(",", "");
            try {
                double val = Double.parseDouble(raw);
                // Avoid capturing tiny percentage numbers like "20%"
                int end = m.end();
                if (end < text.length() && text.charAt(end) == '%') continue;
                if (val > 0) return val;
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String buildDeterministicVerifiedAnswer(
            String question, String sym, Map<String, Object> results, String offlineReason
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("[Verified Backend Financial Summary — Gemini offline: ").append(offlineReason).append("]\n\n");

        Map<String, Object> inc = (Map<String, Object>) results.get("monthly_income");
        Map<String, Object> exp = (Map<String, Object>) results.get("monthly_expenses");
        Map<String, Object> sav = (Map<String, Object>) results.get("savings_summary");
        if (inc != null && exp != null && sav != null) {
            sb.append(String.format(Locale.US,
                    "• Snapshot: Net balance %s%.2f | Est. monthly income %s%.2f | Current month expenses %s%.2f | Monthly savings %s%.2f (%.1f%% rate).\n",
                    sym, ((Number) sav.get("net_balance")).doubleValue(),
                    sym, ((Number) inc.get("estimated_monthly_income")).doubleValue(),
                    sym, ((Number) exp.get("current_month_expenses")).doubleValue(),
                    sym, ((Number) sav.get("monthly_savings")).doubleValue(),
                    ((Number) sav.get("monthly_savings_rate_pct")).doubleValue()));
        }

        if (results.get("category_expenses") instanceof Map<?, ?> catMap) {
            sb.append("• Top spending category: ").append(catMap.get("top_category")).append(".\n");
        }
        if (results.get("expense_forecast") instanceof Map<?, ?> fc) {
            sb.append(String.format(Locale.US,
                    "• Forecast (%s): Projected expense %s%.2f, expected savings %s%.2f (%s).\n",
                    fc.get("next_month"),
                    sym, ((Number) fc.get("predicted_total_expense")).doubleValue(),
                    sym, ((Number) fc.get("expected_savings")).doubleValue(),
                    fc.get("cash_flow_outlook")));
        }
        if (results.get("resilience_score") instanceof Map<?, ?> res) {
            sb.append(String.format(Locale.US,
                    "• Financial Resilience Score: %.1f/100 (%s).\n",
                    ((Number) res.get("total_score")).doubleValue(), res.get("grade")));
        }
        if (results.get("anomaly_and_risk_alerts") instanceof Map<?, ?> anom) {
            sb.append(String.format(Locale.US,
                    "• Risk & Anomalies: Early-warning level %s; %s active unusual activity alert(s).\n",
                    anom.get("early_warning_risk_level"), anom.get("active_alert_count")));
        }
        if (results.get("scenario_simulation") instanceof Map<?, ?> sim) {
            sb.append(String.format(Locale.US,
                    "• Digital Twin Simulation: Monthly savings change %s%.2f, horizon balance impact %s%.2f.\n",
                    sym, ((Number) sim.get("monthly_savings_diff")).doubleValue(),
                    sym, ((Number) sim.get("horizon_balance_diff")).doubleValue()));
        }
        if (results.get("counterfactual_savings_plan") instanceof Map<?, ?> cf) {
            sb.append("• Counterfactual Savings Plan: ").append(cf.get("counterfactual_summary")).append("\n");
        }

        sb.append("\nNote: All figures above are deterministic backend calculations; this is decision support, not professional financial advice.");
        return sb.toString();
    }
}
