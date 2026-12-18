package com.financeapp.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "expense_predictions")
public class ExpensePrediction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String username;

    @Column(name = "target_month", nullable = false, length = 20)
    private String targetMonth;

    @Column(name = "selected_model", nullable = false, length = 100)
    private String selectedModel;

    @Column(name = "data_sufficiency", nullable = false, length = 60)
    private String dataSufficiency;

    @Column(name = "predicted_variable_expense", nullable = false, precision = 19, scale = 8)
    private BigDecimal predictedVariableExpense;

    @Column(name = "recurring_commitments", nullable = false, precision = 19, scale = 8)
    private BigDecimal recurringCommitments;

    @Column(name = "predicted_total_expense", nullable = false, precision = 19, scale = 8)
    private BigDecimal predictedTotalExpense;

    @Column(name = "expected_income", nullable = false, precision = 19, scale = 8)
    private BigDecimal expectedIncome;

    @Column(name = "expected_savings", nullable = false, precision = 19, scale = 8)
    private BigDecimal expectedSavings;

    @Column(name = "ci_low", nullable = false, precision = 19, scale = 8)
    private BigDecimal ciLow;

    @Column(name = "ci_high", nullable = false, precision = 19, scale = 8)
    private BigDecimal ciHigh;

    @Lob
    @Column(name = "details_json", columnDefinition = "TEXT")
    private String detailsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getTargetMonth() { return targetMonth; }
    public void setTargetMonth(String targetMonth) { this.targetMonth = targetMonth; }
    public String getSelectedModel() { return selectedModel; }
    public void setSelectedModel(String selectedModel) { this.selectedModel = selectedModel; }
    public String getDataSufficiency() { return dataSufficiency; }
    public void setDataSufficiency(String dataSufficiency) { this.dataSufficiency = dataSufficiency; }
    public BigDecimal getPredictedVariableExpense() { return predictedVariableExpense; }
    public void setPredictedVariableExpense(BigDecimal predictedVariableExpense) { this.predictedVariableExpense = predictedVariableExpense; }
    public BigDecimal getRecurringCommitments() { return recurringCommitments; }
    public void setRecurringCommitments(BigDecimal recurringCommitments) { this.recurringCommitments = recurringCommitments; }
    public BigDecimal getPredictedTotalExpense() { return predictedTotalExpense; }
    public void setPredictedTotalExpense(BigDecimal predictedTotalExpense) { this.predictedTotalExpense = predictedTotalExpense; }
    public BigDecimal getExpectedIncome() { return expectedIncome; }
    public void setExpectedIncome(BigDecimal expectedIncome) { this.expectedIncome = expectedIncome; }
    public BigDecimal getExpectedSavings() { return expectedSavings; }
    public void setExpectedSavings(BigDecimal expectedSavings) { this.expectedSavings = expectedSavings; }
    public BigDecimal getCiLow() { return ciLow; }
    public void setCiLow(BigDecimal ciLow) { this.ciLow = ciLow; }
    public BigDecimal getCiHigh() { return ciHigh; }
    public void setCiHigh(BigDecimal ciHigh) { this.ciHigh = ciHigh; }
    public String getDetailsJson() { return detailsJson; }
    public void setDetailsJson(String detailsJson) { this.detailsJson = detailsJson; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
