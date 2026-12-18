package com.financeapp.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "anomaly_alerts")
public class AnomalyAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String username;

    @Column(name = "transaction_id")
    private Long transactionId;

    @Column
    private String category;

    @Column(name = "merchant_name")
    private String merchantName;

    @Column(name = "anomaly_type", nullable = false, length = 80)
    private String anomalyType;

    @Column(nullable = false, length = 20)
    private String severity;

    @Column(name = "expected_min", nullable = false, precision = 19, scale = 8)
    private BigDecimal expectedMin;

    @Column(name = "expected_max", nullable = false, precision = 19, scale = 8)
    private BigDecimal expectedMax;

    @Column(name = "actual_amount", nullable = false, precision = 19, scale = 8)
    private BigDecimal actualAmount;

    @Column(name = "anomaly_score", nullable = false)
    private double anomalyScore;

    @Column(nullable = false, length = 1000)
    private String reason;

    @Column(name = "suggested_action", nullable = false, length = 1000)
    private String suggestedAction;

    @Column(name = "classification_note", nullable = false, length = 100)
    private String classificationNote = "UNUSUAL_ACTIVITY_NOT_CONFIRMED_FRAUD";

    @Column(nullable = false)
    private boolean acknowledged = false;

    @Column(name = "detected_at", nullable = false, updatable = false)
    private LocalDateTime detectedAt;

    @PrePersist
    protected void onCreate() {
        if (detectedAt == null) detectedAt = LocalDateTime.now();
        if (classificationNote == null) classificationNote = "UNUSUAL_ACTIVITY_NOT_CONFIRMED_FRAUD";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public Long getTransactionId() { return transactionId; }
    public void setTransactionId(Long transactionId) { this.transactionId = transactionId; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getMerchantName() { return merchantName; }
    public void setMerchantName(String merchantName) { this.merchantName = merchantName; }
    public String getAnomalyType() { return anomalyType; }
    public void setAnomalyType(String anomalyType) { this.anomalyType = anomalyType; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public BigDecimal getExpectedMin() { return expectedMin; }
    public void setExpectedMin(BigDecimal expectedMin) { this.expectedMin = expectedMin; }
    public BigDecimal getExpectedMax() { return expectedMax; }
    public void setExpectedMax(BigDecimal expectedMax) { this.expectedMax = expectedMax; }
    public BigDecimal getActualAmount() { return actualAmount; }
    public void setActualAmount(BigDecimal actualAmount) { this.actualAmount = actualAmount; }
    public double getAnomalyScore() { return anomalyScore; }
    public void setAnomalyScore(double anomalyScore) { this.anomalyScore = anomalyScore; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getSuggestedAction() { return suggestedAction; }
    public void setSuggestedAction(String suggestedAction) { this.suggestedAction = suggestedAction; }
    public String getClassificationNote() { return classificationNote; }
    public void setClassificationNote(String classificationNote) { this.classificationNote = classificationNote; }
    public boolean isAcknowledged() { return acknowledged; }
    public void setAcknowledged(boolean acknowledged) { this.acknowledged = acknowledged; }
    public LocalDateTime getDetectedAt() { return detectedAt; }
    public void setDetectedAt(LocalDateTime detectedAt) { this.detectedAt = detectedAt; }
}
