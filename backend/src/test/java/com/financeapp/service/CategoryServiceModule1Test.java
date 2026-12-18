package com.financeapp.service;

import com.financeapp.dto.CategorizationResult;
import com.financeapp.model.MerchantCategoryMapping;
import com.financeapp.model.Transaction;
import com.financeapp.model.UserCategoryRule;
import com.financeapp.repository.IncomeRepository;
import com.financeapp.repository.MerchantCategoryMappingRepository;
import com.financeapp.repository.TransactionRepository;
import com.financeapp.repository.UserCategoryRuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

class CategoryServiceModule1Test {

    private CategoryService categoryService;
    private TransactionRepository transactionRepository;
    private IncomeRepository incomeRepository;
    private UserCategoryRuleRepository userCategoryRuleRepository;
    private MerchantCategoryMappingRepository merchantCategoryMappingRepository;

    @BeforeEach
    void setUp() {
        categoryService = new CategoryService();
        transactionRepository = Mockito.mock(TransactionRepository.class);
        incomeRepository = Mockito.mock(IncomeRepository.class);
        userCategoryRuleRepository = Mockito.mock(UserCategoryRuleRepository.class);
        merchantCategoryMappingRepository = Mockito.mock(MerchantCategoryMappingRepository.class);

        ReflectionTestUtils.setField(categoryService, "transactionRepository", transactionRepository);
        ReflectionTestUtils.setField(categoryService, "incomeRepository", incomeRepository);
        ReflectionTestUtils.setField(categoryService, "userCategoryRuleRepository", userCategoryRuleRepository);
        ReflectionTestUtils.setField(categoryService, "merchantCategoryMappingRepository", merchantCategoryMappingRepository);

        when(userCategoryRuleRepository.findByUsernameAndActiveTrueOrderByPriorityAsc(anyString())).thenReturn(List.of());
        when(merchantCategoryMappingRepository.findByUsernameAndNormalizedMerchantAndTransactionType(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(transactionRepository.findByUsernameOrderByCreatedAtDesc(anyString())).thenReturn(List.of());
        when(transactionRepository.findByUsernameAndIsManuallyCategorizedTrue(anyString())).thenReturn(List.of());
        when(incomeRepository.findByUsernameAndIsManuallyCategorizedTrue(anyString())).thenReturn(List.of());
    }

    @Test
    @DisplayName("Tier 1: Manual category selection overrides rules and merchant memory")
    void testManualSelectionTakesTopPriority() {
        CategorizationResult result = categoryService.categorizeTransaction(
                "Swiggy dinner", "Swiggy", new BigDecimal("25.00"), LocalDateTime.now(),
                "Entertainment", "EXPENSE", "alice"
        );
        assertEquals("Entertainment", result.category());
        assertEquals("USER", result.confidenceSource());
        assertEquals(1.0, result.confidence());
        assertFalse(result.needsConfirmation());
    }

    @Test
    @DisplayName("Tier 2: User-defined custom rule overrides learned merchant and built-in rules")
    void testUserRuleOverridesBuiltIn() {
        UserCategoryRule rule = new UserCategoryRule();
        rule.setRuleName("Team Lunch Override");
        rule.setPattern("swiggy");
        rule.setMatchType("CONTAINS");
        rule.setTargetCategory("Entertainment");
        rule.setTransactionType("EXPENSE");
        rule.setActive(true);
        when(userCategoryRuleRepository.findByUsernameAndActiveTrueOrderByPriorityAsc("alice"))
                .thenReturn(List.of(rule));

        CategorizationResult result = categoryService.categorizeTransaction(
                "Swiggy team party", "Swiggy", new BigDecimal("40.00"), LocalDateTime.now(),
                null, "EXPENSE", "alice"
        );
        assertEquals("Entertainment", result.category());
        assertEquals("USER_RULE", result.confidenceSource());
        assertFalse(result.needsConfirmation());
    }

    @Test
    @DisplayName("Tier 3: Learned merchant mapping remembers prior user corrections")
    void testLearnedMerchantMapping() {
        MerchantCategoryMapping mapping = new MerchantCategoryMapping();
        mapping.setUsername("alice");
        mapping.setNormalizedMerchant("blue tokai");
        mapping.setDisplayMerchant("Blue Tokai");
        mapping.setCategory("Food & Dining");
        mapping.setTransactionType("EXPENSE");
        mapping.setConfirmationCount(3);

        when(merchantCategoryMappingRepository.findByUsernameAndNormalizedMerchantAndTransactionType(
                "alice", "blue tokai", "EXPENSE"
        )).thenReturn(Optional.of(mapping));

        CategorizationResult result = categoryService.categorizeTransaction(
                "UPI-BLUE TOKAI #912", null, new BigDecimal("5.50"), LocalDateTime.now(),
                null, "EXPENSE", "alice"
        );
        assertEquals("Food & Dining", result.category());
        assertEquals("MERCHANT_MEMORY", result.confidenceSource());
        assertTrue(result.confidence() >= 0.90);
        assertFalse(result.needsConfirmation());
    }

    @Test
    @DisplayName("Tier 5: Java fallback flags low-confidence ML predictions for user confirmation")
    void testLowConfidenceFlaggedForConfirmation() {
        List<Transaction> manual = List.of(
                tx("zxqalpha itemone", "Shopping & Tech"),
                tx("zxqbeta itemone", "Shopping & Tech"),
                tx("zxqgamma itemtwo", "Food & Dining"),
                tx("zxqdelta itemtwo", "Food & Dining"),
                tx("zxqepsilon itemthree", "Transportation")
        );
        when(transactionRepository.findByUsernameAndIsManuallyCategorizedTrue("alice")).thenReturn(manual);

        // Input splits equally between Shopping & Tech and Food & Dining -> confidence ~0.48 < 0.65
        CategorizationResult result = categoryService.categorizeTransaction(
                "zxqalpha zxqdelta", null, new BigDecimal("10.00"), LocalDateTime.now(),
                null, "EXPENSE", "alice"
        );
        assertNotNull(result.confidence());
        assertTrue(result.confidence() < CategoryService.ML_CONFIDENCE_THRESHOLD);
        assertEquals("ML_LOW_CONFIDENCE", result.confidenceSource());
        assertTrue(result.needsConfirmation());
    }

    private Transaction tx(String desc, String cat) {
        Transaction t = new Transaction(new BigDecimal("10.00"), desc, "UPI", "alice");
        t.setCategory(cat);
        t.setManuallyCategorized(true);
        return t;
    }
}
