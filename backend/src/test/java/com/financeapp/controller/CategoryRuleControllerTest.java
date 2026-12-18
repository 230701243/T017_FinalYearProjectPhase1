package com.financeapp.controller;

import com.financeapp.dto.ExpenseRequest;
import com.financeapp.dto.UserCategoryRuleRequest;
import com.financeapp.model.Transaction;
import com.financeapp.model.User;
import com.financeapp.repository.MerchantCategoryMappingRepository;
import com.financeapp.repository.TransactionRepository;
import com.financeapp.repository.UserCategoryRuleRepository;
import com.financeapp.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CategoryRuleControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CategoryRuleController categoryRuleController;

    @Autowired
    private ExpenseController expenseController;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private UserCategoryRuleRepository userCategoryRuleRepository;

    @Autowired
    private MerchantCategoryMappingRepository merchantCategoryMappingRepository;

    @Autowired
    private UserRepository userRepository;

    private Authentication aliceAuth;
    private Authentication bobAuth;

    @BeforeEach
    void setUp() {
        transactionRepository.deleteAll();
        userCategoryRuleRepository.deleteAll();
        merchantCategoryMappingRepository.deleteAll();
        userRepository.deleteAll();

        userRepository.save(new User("alice", "alice@test.com", "pass", "US", "USD"));
        userRepository.save(new User("bob", "bob@test.com", "pass", "US", "USD"));

        aliceAuth = new UsernamePasswordAuthenticationToken("alice", "pass", Collections.emptyList());
        bobAuth = new UsernamePasswordAuthenticationToken("bob", "pass", Collections.emptyList());
    }

    @Test
    @DisplayName("User custom rule classifies matching expense and merchant memory remembers corrections")
    void testUserRuleAndMerchantMemoryEndToEnd() {
        UserCategoryRuleRequest ruleReq = new UserCategoryRuleRequest();
        ruleReq.setRuleName("Custom Bolt Rule");
        ruleReq.setPattern("bolt");
        ruleReq.setMatchType("CONTAINS");
        ruleReq.setTargetCategory("Transportation");
        ruleReq.setTransactionType("EXPENSE");
        ruleReq.setPriority(1);

        ResponseEntity<?> createdRule = categoryRuleController.createUserRule(ruleReq, aliceAuth);
        assertEquals(HttpStatus.CREATED, createdRule.getStatusCode());

        ExpenseRequest exp1 = new ExpenseRequest(new BigDecimal("14.50"), "Bolt scooter city trip", "UPI");
        Transaction saved1 = expenseController.addExpense(exp1, aliceAuth).getBody();
        assertNotNull(saved1);
        assertEquals("Transportation", saved1.getCategory());
        assertEquals("USER_RULE", saved1.getConfidenceSource());
        assertFalse(saved1.getNeedsConfirmation());

        // Manual correction on unknown merchant teaches merchant memory for future transactions
        ExpenseRequest exp2 = new ExpenseRequest(new BigDecimal("18.00"), "Kochi Artisan Roasters", "Credit");
        exp2.setCategory("Food & Dining");
        exp2.setMerchantName("Kochi Artisan");
        Transaction saved2 = expenseController.addExpense(exp2, aliceAuth).getBody();
        assertNotNull(saved2);
        assertEquals("Food & Dining", saved2.getCategory());
        assertEquals("USER", saved2.getConfidenceSource());

        ExpenseRequest exp3 = new ExpenseRequest(new BigDecimal("9.25"), "Kochi Artisan espresso", "Credit");
        exp3.setMerchantName("Kochi Artisan");
        Transaction saved3 = expenseController.addExpense(exp3, aliceAuth).getBody();
        assertNotNull(saved3);
        assertEquals("Food & Dining", saved3.getCategory());
        assertEquals("MERCHANT_MEMORY", saved3.getConfidenceSource());
    }

    @Test
    @DisplayName("Confirm category and delete expense enforce strict user isolation")
    void testConfirmAndDeleteIsolation() {
        ExpenseRequest req = new ExpenseRequest(new BigDecimal("22.00"), "Unknown Mystery Vendor", "UPI");
        Transaction saved = expenseController.addExpense(req, aliceAuth).getBody();
        assertNotNull(saved);
        assertEquals("Uncategorized", saved.getCategory());
        assertTrue(saved.getNeedsConfirmation());

        // Bob cannot delete Alice's expense
        ResponseEntity<?> bobDelete = expenseController.deleteExpense(saved.getId(), bobAuth);
        assertEquals(HttpStatus.FORBIDDEN, bobDelete.getStatusCode());

        // Alice deletes her expense
        ResponseEntity<?> aliceDelete = expenseController.deleteExpense(saved.getId(), aliceAuth);
        assertEquals(HttpStatus.NO_CONTENT, aliceDelete.getStatusCode());
        assertFalse(transactionRepository.findById(saved.getId()).isPresent());
    }

    @Test
    @DisplayName("Unauthenticated PUT /api/currencies/{code} is blocked")
    void testCurrencyPutRequiresAuthentication() throws Exception {
        mockMvc.perform(put("/api/currencies/INR")
                        .contentType("application/json")
                        .content("{\"countryCode\":\"IN\",\"currencySymbol\":\"₹\",\"exchangeRateToUsd\":99.0,\"currencyName\":\"INR\"}"))
                .andExpect(status().isForbidden());
    }
}
