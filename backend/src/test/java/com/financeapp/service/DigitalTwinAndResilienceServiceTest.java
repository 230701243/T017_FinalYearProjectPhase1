package com.financeapp.service;

import com.financeapp.model.FinancialScenario;
import com.financeapp.model.Income;
import com.financeapp.model.SavingsGoal;
import com.financeapp.model.Transaction;
import com.financeapp.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class DigitalTwinAndResilienceServiceTest {

    @Autowired
    private DigitalTwinAndResilienceService twinService;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private IncomeRepository incomeRepository;

    @Autowired
    private SavingsGoalRepository savingsGoalRepository;

    @Autowired
    private FinancialScenarioRepository scenarioRepository;

    @Autowired
    private FinancialResilienceHistoryRepository resilienceHistoryRepository;

    @BeforeEach
    void setUp() {
        resilienceHistoryRepository.deleteAll();
        scenarioRepository.deleteAll();
        savingsGoalRepository.deleteAll();
        transactionRepository.deleteAll();
        incomeRepository.deleteAll();

        Income inc = new Income(new BigDecimal("2000.00"), "Salary", "Salary", "alice");
        inc.setCategory("Income & Salary");
        inc.setConfidenceSource("RULE");
        incomeRepository.save(inc);

        Transaction food = new Transaction(new BigDecimal("400.00"), "Groceries & Dining", "UPI", "alice");
        food.setCategory("Food & Dining");
        food.setConfidenceSource("RULE");
        transactionRepository.save(food);

        Transaction shop = new Transaction(new BigDecimal("300.00"), "Amazon gadgets", "Credit", "alice");
        shop.setCategory("Shopping & Tech");
        shop.setConfidenceSource("RULE");
        transactionRepository.save(shop);

        SavingsGoal goal = new SavingsGoal("Laptop", new BigDecimal("2400.00"), new BigDecimal("400.00"), LocalDate.now().plusMonths(1), "alice");
        goal.setPriority("HIGH");
        savingsGoalRepository.save(goal);
    }

    @Test
    @DisplayName("Digital twin simulation never mutates real transaction count and supports save/compare isolation")
    void testDigitalTwinIsolationAndScenarioComparison() {
        long txCountBefore = transactionRepository.count();

        Map<String, Object> sim = twinService.simulateDigitalTwin("alice", Map.of(
                "income_delta", 200.0,
                "category_pct_adjustments", Map.of("Shopping & Tech", -50.0),
                "one_off_purchase_amount", 300.0,
                "one_off_purchase_month", 2,
                "horizon_months", 12
        ));

        assertEquals(txCountBefore, transactionRepository.count(), "Simulations must NEVER insert real transactions");
        assertEquals("SIMULATED_ONLY_NO_DB_TRANSACTIONS_MODIFIED", sim.get("isolation_guarantee"));

        @SuppressWarnings("unchecked")
        Map<String, Object> delta = (Map<String, Object>) sim.get("delta");
        assertTrue(((Number) delta.get("monthly_savings_diff")).doubleValue() > 0);

        FinancialScenario saved = twinService.saveScenario("alice", "Trim Shopping + Raise", "Test plan", Map.of(
                "income_delta", 200.0,
                "category_pct_adjustments", Map.of("Shopping & Tech", -50.0)
        ));
        assertNotNull(saved.getId());

        // Bob cannot delete Alice's saved scenario
        assertThrows(ResponseStatusException.class, () -> twinService.deleteScenario("bob", saved.getId()));

        Map<String, Object> compared = twinService.compareSavedScenarios("alice", List.of(saved.getId()));
        assertEquals(1, compared.get("count"));
    }

    @Test
    @DisplayName("Resilience score documents formula, persists history, and excludes missing debt cleanly")
    void testResilienceScoreAndCounterfactual() {
        Map<String, Object> res = twinService.calculateResilienceScore("alice", null);
        double score = ((Number) res.get("total_score")).doubleValue();
        assertTrue(score >= 0.0 && score <= 100.0);
        assertEquals("NOT_PROVIDED_EXCLUDED", res.get("debt_burden_status"));
        assertNotNull(res.get("formula_documentation"));
        assertNotNull(res.get("disclaimer"));
        assertEquals(1, resilienceHistoryRepository.findByUsernameOrderByRecordedAtDesc("alice").size());

        List<SavingsGoal> goals = savingsGoalRepository.findByUsernameOrderByCreatedAtDesc("alice");
        Map<String, Object> cf = twinService.computeGoalCounterfactuals("alice", goals.get(0).getId(), null, 1);
        assertNotNull(cf.get("counterfactual_summary"));
        assertNotNull(cf.get("recommended_cuts"));
    }
}
