package com.financeapp.controller;

import com.financeapp.model.AnomalyAlert;
import com.financeapp.model.FinancialScenario;
import com.financeapp.model.Subscription;
import com.financeapp.service.DigitalTwinAndResilienceService;
import com.financeapp.service.FinancialIntelligenceService;
import com.financeapp.service.IntelligentAssistantService;
import com.financeapp.service.RecurringPaymentIntelligenceService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/intelligence")
public class IntelligenceController {

    private final FinancialIntelligenceService intelligenceService;
    private final DigitalTwinAndResilienceService digitalTwinService;
    private final RecurringPaymentIntelligenceService recurringService;
    private final IntelligentAssistantService intelligentAssistantService;

    public IntelligenceController(
            FinancialIntelligenceService intelligenceService,
            DigitalTwinAndResilienceService digitalTwinService,
            RecurringPaymentIntelligenceService recurringService,
            IntelligentAssistantService intelligentAssistantService
    ) {
        this.intelligenceService = intelligenceService;
        this.digitalTwinService = digitalTwinService;
        this.recurringService = recurringService;
        this.intelligentAssistantService = intelligentAssistantService;
    }

    @GetMapping("/forecast")
    public ResponseEntity<Map<String, Object>> getAdvancedForecast(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.computeAdvancedForecast(authentication.getName()));
    }

    @PostMapping("/forecast/evaluate")
    public ResponseEntity<Map<String, Object>> evaluateForecastModels(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.evaluateForecastModels(authentication.getName()));
    }

    @GetMapping("/anomalies")
    public ResponseEntity<Map<String, Object>> getAnomalies(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.detectAndSyncAnomalies(authentication.getName()));
    }

    @PostMapping("/anomalies/{id}/acknowledge")
    public ResponseEntity<AnomalyAlert> acknowledgeAnomaly(
            @PathVariable Long id,
            Authentication authentication
    ) {
        return ResponseEntity.ok(intelligenceService.acknowledgeAnomaly(authentication.getName(), id));
    }

    @PostMapping("/anomalies/evaluate")
    public ResponseEntity<Map<String, Object>> evaluateAnomalyModels(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.evaluateAnomalyModels(authentication.getName()));
    }

    @GetMapping("/early-warning")
    public ResponseEntity<Map<String, Object>> getEarlyWarning(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.analyzeCrisisEarlyWarning(authentication.getName()));
    }

    @GetMapping("/digital-twin")
    public ResponseEntity<Map<String, Object>> getDigitalTwin(Authentication authentication) {
        return ResponseEntity.ok(digitalTwinService.buildDigitalTwinSnapshot(authentication.getName()));
    }

    @PostMapping("/digital-twin/simulate")
    public ResponseEntity<Map<String, Object>> simulateDigitalTwin(
            @RequestBody Map<String, Object> params,
            Authentication authentication
    ) {
        return ResponseEntity.ok(digitalTwinService.simulateDigitalTwin(authentication.getName(), params));
    }

    @GetMapping("/scenarios")
    public ResponseEntity<List<FinancialScenario>> listScenarios(Authentication authentication) {
        return ResponseEntity.ok(digitalTwinService.listScenarios(authentication.getName()));
    }

    @PostMapping("/scenarios")
    @SuppressWarnings("unchecked")
    public ResponseEntity<FinancialScenario> saveScenario(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        String name = body.get("name") != null ? String.valueOf(body.get("name")) : "";
        String desc = body.get("description") != null ? String.valueOf(body.get("description")) : null;
        Map<String, Object> params = body.get("parameters") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : body;
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(digitalTwinService.saveScenario(authentication.getName(), name, desc, params));
    }

    @DeleteMapping("/scenarios/{id}")
    public ResponseEntity<Void> deleteScenario(@PathVariable Long id, Authentication authentication) {
        digitalTwinService.deleteScenario(authentication.getName(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/scenarios/compare")
    public ResponseEntity<Map<String, Object>> compareScenarios(
            @RequestBody(required = false) Map<String, List<Long>> body,
            Authentication authentication
    ) {
        List<Long> ids = body != null ? body.get("scenarioIds") : List.of();
        return ResponseEntity.ok(digitalTwinService.compareSavedScenarios(authentication.getName(), ids));
    }

    @GetMapping("/resilience-score")
    public ResponseEntity<Map<String, Object>> getResilienceScore(
            @RequestParam(required = false) Double monthlyDebtPayment,
            Authentication authentication
    ) {
        return ResponseEntity.ok(digitalTwinService.calculateResilienceScore(authentication.getName(), monthlyDebtPayment));
    }

    @PostMapping("/counterfactual-plan")
    public ResponseEntity<Map<String, Object>> getCounterfactualPlan(
            @RequestBody(required = false) Map<String, Object> body,
            Authentication authentication
    ) {
        Long goalId = body != null && body.get("goalId") instanceof Number n ? n.longValue() : null;
        Double targetAmt = body != null && body.get("targetAmount") instanceof Number n ? n.doubleValue() : null;
        Integer targetMonths = body != null && body.get("targetMonths") instanceof Number n ? n.intValue() : null;
        return ResponseEntity.ok(digitalTwinService.computeGoalCounterfactuals(
                authentication.getName(), goalId, targetAmt, targetMonths
        ));
    }

    @GetMapping("/recurring")
    public ResponseEntity<Map<String, Object>> getRecurringIntelligence(Authentication authentication) {
        return ResponseEntity.ok(recurringService.analyzeRecurringPayments(authentication.getName()));
    }

    @PostMapping("/recurring/confirm")
    public ResponseEntity<Subscription> confirmRecurring(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        String name = String.valueOf(body.getOrDefault("name", "Recurring Payment"));
        BigDecimal amt = body.get("amount") instanceof Number n
                ? BigDecimal.valueOf(n.doubleValue())
                : BigDecimal.ONE;
        String category = String.valueOf(body.getOrDefault("category", "Subscriptions"));
        String cycle = String.valueOf(body.getOrDefault("billingCycle", "MONTHLY"));
        int dueDay = body.get("dueDay") instanceof Number n ? n.intValue() : 1;
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(recurringService.confirmDetectedPattern(authentication.getName(), name, amt, category, cycle, dueDay));
    }

    @PostMapping("/recurring/dismiss")
    public ResponseEntity<Void> dismissRecurring(
            @RequestBody Map<String, String> body,
            Authentication authentication
    ) {
        recurringService.dismissDetectedPattern(authentication.getName(), body.get("normalizedMerchant"));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/behaviour")
    public ResponseEntity<Map<String, Object>> getBehaviourProfile(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.analyzeBehaviourProfile(authentication.getName()));
    }

    @PostMapping("/behaviour/evaluate")
    public ResponseEntity<Map<String, Object>> evaluateBehaviour(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.evaluateBehaviourClustering(authentication.getName()));
    }

    @PostMapping("/explain/categorize")
    public ResponseEntity<Map<String, Object>> explainCategorize(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        String desc = body.get("description") != null ? String.valueOf(body.get("description")) : "";
        String merch = body.get("merchantName") != null ? String.valueOf(body.get("merchantName")) : null;
        Double amt = body.get("amount") instanceof Number n ? n.doubleValue() : 0.0;
        return ResponseEntity.ok(intelligenceService.explainCategorizationWithShap(authentication.getName(), desc, merch, amt));
    }

    @GetMapping("/explain/forecast")
    public ResponseEntity<Map<String, Object>> explainForecast(Authentication authentication) {
        return ResponseEntity.ok(intelligenceService.explainForecastWithShap(authentication.getName()));
    }

    @GetMapping("/explain/anomaly")
    public ResponseEntity<Map<String, Object>> explainAnomaly(
            @RequestParam(required = false) Long transactionId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(intelligenceService.explainAnomalyWithShap(authentication.getName(), transactionId));
    }

    @PostMapping("/research/ablation")
    public ResponseEntity<Map<String, Object>> runAblation(
            @RequestParam(defaultValue = "EXPENSE") String transactionType
    ) {
        return ResponseEntity.ok(intelligenceService.runCategorizationAblation(transactionType));
    }

    @PostMapping("/assistant/ask")
    public ResponseEntity<Map<String, Object>> askIntelligentAssistant(
            @RequestBody Map<String, String> body,
            Authentication authentication
    ) {
        String question = body != null ? body.getOrDefault("question", "") : "";
        return ResponseEntity.ok(intelligentAssistantService.answerQuestion(authentication.getName(), question));
    }
}
