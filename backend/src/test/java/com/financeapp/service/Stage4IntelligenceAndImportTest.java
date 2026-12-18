package com.financeapp.service;

import com.financeapp.model.Subscription;
import com.financeapp.model.Transaction;
import com.financeapp.model.User;
import com.financeapp.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class Stage4IntelligenceAndImportTest {

    @Autowired
    private RecurringPaymentIntelligenceService recurringService;

    @Autowired
    private DocumentImportService documentImportService;

    @Autowired
    private FinancialIntelligenceService intelligenceService;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private DismissedRecurringPatternRepository dismissedRepository;

    @Autowired
    private UserBehaviourProfileRepository behaviourProfileRepository;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        behaviourProfileRepository.deleteAll();
        dismissedRepository.deleteAll();
        subscriptionRepository.deleteAll();
        transactionRepository.deleteAll();
        userRepository.deleteAll();

        userRepository.save(new User("alice", "alice@test.com", "pass", "US", "USD"));
    }

    @Test
    @DisplayName("Module 10: Detects recurring patterns, price increases, confirm & dismiss")
    void testRecurringDetectionAndPriceHike() {
        LocalDateTime now = LocalDateTime.now();
        for (int m = 3; m >= 1; m--) {
            Transaction t = new Transaction(
                    m == 1 ? new BigDecimal("25.00") : new BigDecimal("15.00"),
                    "StreamBox Monthly",
                    "Credit",
                    "alice"
            );
            t.setMerchantName("streambox");
            t.setCategory("Subscriptions");
            t.setConfidenceSource("RULE");
            t.setCreatedAt(now.minusDays(m * 30L));
            transactionRepository.save(t);
        }

        Map<String, Object> rec = recurringService.analyzeRecurringPayments("alice");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) rec.get("detected_candidates");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> hikes = (List<Map<String, Object>>) rec.get("cost_increase_warnings");

        assertFalse(candidates.isEmpty());
        assertEquals("MONTHLY", candidates.get(0).get("billing_cycle"));
        assertFalse(hikes.isEmpty());

        Subscription confirmed = recurringService.confirmDetectedPattern(
                "alice", "StreamBox", new BigDecimal("25.00"), "Subscriptions", "MONTHLY", 5);
        assertNotNull(confirmed.getId());

        Map<String, Object> afterConfirm = recurringService.analyzeRecurringPayments("alice");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> remainingCands = (List<Map<String, Object>>) afterConfirm.get("detected_candidates");
        assertTrue(remainingCands.isEmpty());
    }

    @Test
    @DisplayName("Module 11: CSV preview detects duplicates and never saves until confirmed")
    void testCsvPreviewDuplicateDetectionAndConfirm() {
        Transaction existing = new Transaction(new BigDecimal("18.50"), "Trader Joe Groceries", "UPI", "alice");
        existing.setCategory("Food & Dining");
        existing.setConfidenceSource("RULE");
        existing.setCreatedAt(LocalDateTime.of(2026, 12, 10, 12, 0));
        transactionRepository.save(existing);

        String csv = "Date,Description,Amount,Type\n" +
                "2026-12-10,Trader Joe Groceries,18.50,DEBIT\n" +
                "2026-12-12,Metro Transit Card,12.00,DEBIT\n";

        MockMultipartFile file = new MockMultipartFile(
                "file", "statement.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));

        long countBefore = transactionRepository.count();
        Map<String, Object> preview = documentImportService.previewDocument(file, "alice", "USD");
        assertEquals(countBefore, transactionRepository.count(), "Preview must NEVER save transactions");
        assertEquals("PREVIEW_READY", preview.get("extraction_status"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) preview.get("candidates");
        assertEquals(2, candidates.size());
        assertTrue(Boolean.TRUE.equals(candidates.get(0).get("isDuplicate")));
        assertFalse(Boolean.TRUE.equals(candidates.get(0).get("selected")));
        assertFalse(Boolean.TRUE.equals(candidates.get(1).get("isDuplicate")));
        assertTrue(Boolean.TRUE.equals(candidates.get(1).get("selected")));

        Map<String, Object> confirmed = documentImportService.confirmImport("alice", candidates, "USD");
        assertEquals(1, confirmed.get("saved_expenses"));
        assertEquals(countBefore + 1, transactionRepository.count());
    }

    @Test
    @DisplayName("Module 12: Adaptive behaviour profile persists analytical pattern and drift status")
    void testBehaviourProfile() {
        Transaction t = new Transaction(new BigDecimal("45.00"), "Grocery store", "UPI", "alice");
        t.setCategory("Food & Dining");
        t.setConfidenceSource("RULE");
        transactionRepository.save(t);

        Map<String, Object> profile = intelligenceService.analyzeBehaviourProfile("alice");
        assertNotNull(profile.get("analytical_pattern"));
        assertNotNull(profile.get("drift_monitoring"));
        assertEquals(1, behaviourProfileRepository.findByUsernameOrderByUpdatedAtDesc("alice").size());
    }
}
