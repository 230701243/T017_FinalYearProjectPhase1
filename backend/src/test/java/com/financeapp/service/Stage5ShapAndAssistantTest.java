package com.financeapp.service;

import com.financeapp.model.Income;
import com.financeapp.model.SavingsGoal;
import com.financeapp.model.Transaction;
import com.financeapp.model.User;
import com.financeapp.repository.IncomeRepository;
import com.financeapp.repository.SavingsGoalRepository;
import com.financeapp.repository.TransactionRepository;
import com.financeapp.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.annotation.DirtiesContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class Stage5ShapAndAssistantTest {

    @Autowired
    private FinancialToolsService toolsService;

    @Autowired
    private IntelligentAssistantService assistantService;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private IncomeRepository incomeRepository;

    @Autowired
    private SavingsGoalRepository savingsGoalRepository;

    @Autowired
    private UserRepository userRepository;

    @MockBean
    private LlmService llmService;

    @BeforeEach
    void setUp() {
        savingsGoalRepository.deleteAll();
        transactionRepository.deleteAll();
        incomeRepository.deleteAll();
        userRepository.deleteAll();

        userRepository.save(new User("alice", "secret.alice@private.com", "pass", "US", "USD"));
        Income inc = new Income(new BigDecimal("3000.00"), "Salary", "Salary", "alice");
        inc.setCategory("Income & Salary");
        inc.setConfidenceSource("RULE");
        incomeRepository.save(inc);

        Transaction shop = new Transaction(new BigDecimal("600.00"), "Amazon electronics", "Credit", "alice");
        shop.setCategory("Shopping & Tech");
        shop.setConfidenceSource("RULE");
        transactionRepository.save(shop);

        SavingsGoal goal = new SavingsGoal("Laptop", new BigDecimal("2000.00"), new BigDecimal("500.00"), LocalDate.now().plusMonths(4), "alice");
        savingsGoalRepository.save(goal);
    }

    @Test
    @DisplayName("All 10 verified backend tools return deterministic user-isolated figures")
    void testAll10BackendTools() {
        assertEquals(3000.0, ((Number) toolsService.getMonthlyIncome("alice").get("current_month_income")).doubleValue());
        assertEquals(600.0, ((Number) toolsService.getMonthlyExpenses("alice").get("current_month_expenses")).doubleValue());
        assertEquals("Shopping & Tech", toolsService.getCategoryWiseExpenses("alice").get("top_category"));
        assertEquals(2400.0, ((Number) toolsService.getSavingsSummary("alice").get("net_balance")).doubleValue());
        assertNotNull(toolsService.getFinancialResilienceScore("alice").get("total_score"));
        assertNotNull(toolsService.getExpenseForecast("alice").get("predicted_total_expense"));
        assertNotNull(toolsService.getAnomalyAlerts("alice").get("early_warning_risk_level"));
        assertNotNull(toolsService.simulateFinancialScenario("alice", Map.of("income_delta", 100.0)).get("monthly_savings_diff"));
        assertFalse(((List<?>) toolsService.getSavingsGoalProgress("alice").get("goals")).isEmpty());
        assertNotNull(toolsService.getRecurringPayments("alice").get("confirmed_monthly_commitment"));
    }

    @Test
    @DisplayName("Gemini assistant invokes verified tools, anonymizes PII, and handles offline fallback honestly")
    void testIntelligentAssistantToolRoutingAndPiiMinimization() {
        when(llmService.isApiKeyConfigured()).thenReturn(true);
        when(llmService.generateCompletion(anyString(), anyString()))
                .thenReturn("If you reduce Shopping & Tech by 20%, your monthly savings increase based on the verified simulation.");

        Map<String, Object> res = assistantService.answerQuestion(
                "alice",
                "What will happen if I reduce shopping expenses by 20% and what are my biggest financial risks?"
        );

        @SuppressWarnings("unchecked")
        List<String> tools = (List<String>) res.get("tools_invoked");
        assertTrue(tools.contains("simulateFinancialScenario"));
        assertTrue(tools.contains("getAnomalyAlerts"));
        assertTrue(Boolean.TRUE.equals(res.get("gemini_active")));

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(llmService).generateCompletion(anyString(), payloadCaptor.capture());
        String sentPayload = payloadCaptor.getValue();
        assertFalse(sentPayload.contains("secret.alice@private.com"), "Email PII must never be sent to Gemini");
        assertFalse(sentPayload.contains("\"username\""), "Username must not be sent to Gemini");

        // Offline fallback test: must honestly report offline status with verified numbers
        when(llmService.isApiKeyConfigured()).thenReturn(false);
        Map<String, Object> offlineRes = assistantService.answerQuestion("alice", "Can I afford a $500 purchase?");
        assertFalse(Boolean.TRUE.equals(offlineRes.get("gemini_active")));
        assertTrue(String.valueOf(offlineRes.get("answer")).contains("Verified Backend Financial Summary"));
    }
}
