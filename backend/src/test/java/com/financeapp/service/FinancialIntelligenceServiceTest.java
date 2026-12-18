package com.financeapp.service;

import com.financeapp.model.AnomalyAlert;
import com.financeapp.model.Income;
import com.financeapp.model.Subscription;
import com.financeapp.model.Transaction;
import com.financeapp.repository.AnomalyAlertRepository;
import com.financeapp.repository.IncomeRepository;
import com.financeapp.repository.SubscriptionRepository;
import com.financeapp.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class FinancialIntelligenceServiceTest {

    @Autowired
    private FinancialIntelligenceService intelligenceService;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private IncomeRepository incomeRepository;

    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private AnomalyAlertRepository anomalyAlertRepository;

    @BeforeEach
    void setUp() {
        anomalyAlertRepository.deleteAll();
        subscriptionRepository.deleteAll();
        transactionRepository.deleteAll();
        incomeRepository.deleteAll();
    }

    @Test
    @DisplayName("Subscription normalization scales annual and weekly billing cycles accurately")
    void testSubscriptionCycleNormalization() {
        Subscription annual = new Subscription();
        annual.setAmount(new BigDecimal("120.00"));
        annual.setBillingCycle("ANNUAL");
        annual.setActive(true);

        Subscription weekly = new Subscription();
        weekly.setAmount(new BigDecimal("10.00"));
        weekly.setBillingCycle("WEEKLY");
        weekly.setActive(true);

        BigDecimal total = FinancialIntelligenceService.sumNormalizedMonthlySubscriptions(List.of(annual, weekly));
        // 10.00 + 43.333 = 53.333
        assertTrue(total.doubleValue() > 53.0 && total.doubleValue() < 53.5);
    }

    @Test
    @DisplayName("Modules 2, 3, 4 produce forecasts, non-fraud anomaly alerts, and early warning with isolation")
    void testForecastAnomalyAndEarlyWarning() {
        Income inc = new Income(new BigDecimal("1000.00"), "Monthly Salary", "Salary", "alice");
        inc.setCategory("Income & Salary");
        inc.setConfidenceSource("RULE");
        incomeRepository.save(inc);

        for (int i = 0; i < 6; i++) {
            Transaction normal = new Transaction(new BigDecimal("20.00"), "Daily grocery", "UPI", "alice");
            normal.setCategory("Food & Dining");
            normal.setConfidenceSource("RULE");
            normal.setCreatedAt(LocalDateTime.now().minusDays(i + 1));
            transactionRepository.save(normal);
        }

        // Spike outlier
        Transaction spike = new Transaction(new BigDecimal("450.00"), "Luxury banquet", "Credit", "alice");
        spike.setCategory("Food & Dining");
        spike.setConfidenceSource("USER");
        transactionRepository.save(spike);

        Subscription upcomingSub = new Subscription();
        upcomingSub.setUsername("alice");
        upcomingSub.setName("Cloud Plan");
        upcomingSub.setAmount(new BigDecimal("350.00"));
        upcomingSub.setCategory("Subscriptions");
        upcomingSub.setDueDay(LocalDate.now().plusDays(3).getDayOfMonth());
        upcomingSub.setBillingCycle("MONTHLY");
        upcomingSub.setActive(true);
        subscriptionRepository.save(upcomingSub);

        // Module 2 Forecast
        Map<String, Object> forecast = intelligenceService.computeAdvancedForecast("alice");
        assertNotNull(forecast.get("next_month"));
        assertNotNull(forecast.get("confidence_interval_90"));
        assertEquals("CURRENT_MONTH", forecast.get("income_source_mode"));

        // Module 3 Anomaly detection + acknowledgment isolation
        Map<String, Object> anomalies = intelligenceService.detectAndSyncAnomalies("alice");
        @SuppressWarnings("unchecked")
        List<AnomalyAlert> alerts = (List<AnomalyAlert>) anomalies.get("alerts");
        assertFalse(alerts.isEmpty());
        AnomalyAlert first = alerts.get(0);
        assertEquals("UNUSUAL_ACTIVITY_NOT_CONFIRMED_FRAUD", first.getClassificationNote());
        assertFalse(first.isAcknowledged());

        // Bob cannot acknowledge Alice's alert
        assertThrows(ResponseStatusException.class, () -> intelligenceService.acknowledgeAnomaly("bob", first.getId()));

        AnomalyAlert acked = intelligenceService.acknowledgeAnomaly("alice", first.getId());
        assertTrue(acked.isAcknowledged());

        // Module 4 Early Warning
        Map<String, Object> warning = intelligenceService.analyzeCrisisEarlyWarning("alice");
        assertNotNull(warning.get("risk_level"));
        assertNotNull(warning.get("methodology"));
        assertNotNull(warning.get("limitations"));
        assertTrue(warning.get("warnings") instanceof List<?>);
    }
}
