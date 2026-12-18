package com.financeapp.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "financial_resilience_history")
public class FinancialResilienceHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String username;

    @Column(name = "total_score", nullable = false)
    private double totalScore;

    @Column(nullable = false, length = 30)
    private String grade;

    @Column(name = "savings_rate_score", nullable = false)
    private double savingsRateScore;

    @Column(name = "emergency_reserve_score", nullable = false)
    private double emergencyReserveScore;

    @Column(name = "income_stability_score", nullable = false)
    private double incomeStabilityScore;

    @Column(name = "expense_volatility_score", nullable = false)
    private double expenseVolatilityScore;

    @Column(name = "commitment_ratio_score", nullable = false)
    private double commitmentRatioScore;

    @Column(name = "cash_flow_stability_score", nullable = false)
    private double cashFlowStabilityScore;

    @Column(name = "debt_burden_included", nullable = false)
    private boolean debtBurdenIncluded = false;

    @Lob
    @Column(name = "details_json", columnDefinition = "TEXT")
    private String detailsJson;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private LocalDateTime recordedAt;

    @PrePersist
    protected void onCreate() {
        if (recordedAt == null) recordedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public double getTotalScore() { return totalScore; }
    public void setTotalScore(double totalScore) { this.totalScore = totalScore; }
    public String getGrade() { return grade; }
    public void setGrade(String grade) { this.grade = grade; }
    public double getSavingsRateScore() { return savingsRateScore; }
    public void setSavingsRateScore(double savingsRateScore) { this.savingsRateScore = savingsRateScore; }
    public double getEmergencyReserveScore() { return emergencyReserveScore; }
    public void setEmergencyReserveScore(double emergencyReserveScore) { this.emergencyReserveScore = emergencyReserveScore; }
    public double getIncomeStabilityScore() { return incomeStabilityScore; }
    public void setIncomeStabilityScore(double incomeStabilityScore) { this.incomeStabilityScore = incomeStabilityScore; }
    public double getExpenseVolatilityScore() { return expenseVolatilityScore; }
    public void setExpenseVolatilityScore(double expenseVolatilityScore) { this.expenseVolatilityScore = expenseVolatilityScore; }
    public double getCommitmentRatioScore() { return commitmentRatioScore; }
    public void setCommitmentRatioScore(double commitmentRatioScore) { this.commitmentRatioScore = commitmentRatioScore; }
    public double getCashFlowStabilityScore() { return cashFlowStabilityScore; }
    public void setCashFlowStabilityScore(double cashFlowStabilityScore) { this.cashFlowStabilityScore = cashFlowStabilityScore; }
    public boolean isDebtBurdenIncluded() { return debtBurdenIncluded; }
    public void setDebtBurdenIncluded(boolean debtBurdenIncluded) { this.debtBurdenIncluded = debtBurdenIncluded; }
    public String getDetailsJson() { return detailsJson; }
    public void setDetailsJson(String detailsJson) { this.detailsJson = detailsJson; }
    public LocalDateTime getRecordedAt() { return recordedAt; }
    public void setRecordedAt(LocalDateTime recordedAt) { this.recordedAt = recordedAt; }
}
