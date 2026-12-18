package com.financeapp.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ml_model_evaluations")
public class MlModelEvaluation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String username;

    @Column(name = "task_type", nullable = false, length = 50)
    private String taskType; // CATEGORIZATION, FORECASTING, ANOMALY, CLUSTERING

    @Column(name = "transaction_type", nullable = false, length = 20)
    private String transactionType = "EXPENSE";

    @Column(name = "model_name", nullable = false, length = 100)
    private String modelName;

    @Column(name = "dataset_type", nullable = false, length = 50)
    private String datasetType; // USER_HISTORY or SYNTHETIC_BENCHMARK

    @Column(name = "sample_count", nullable = false)
    private int sampleCount;

    @Column
    private Double accuracy;

    @Column(name = "precision_macro")
    private Double precisionMacro;

    @Column(name = "recall_macro")
    private Double recallMacro;

    @Column(name = "macro_f1")
    private Double macroF1;

    @Lob
    @Column(name = "metrics_json", columnDefinition = "TEXT")
    private String metricsJson;

    @Column(name = "evaluated_at", nullable = false, updatable = false)
    private LocalDateTime evaluatedAt;

    @PrePersist
    protected void onCreate() {
        if (evaluatedAt == null) {
            evaluatedAt = LocalDateTime.now();
        }
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }

    public String getTransactionType() { return transactionType; }
    public void setTransactionType(String transactionType) { this.transactionType = transactionType; }

    public String getModelName() { return modelName; }
    public void setModelName(String modelName) { this.modelName = modelName; }

    public String getDatasetType() { return datasetType; }
    public void setDatasetType(String datasetType) { this.datasetType = datasetType; }

    public int getSampleCount() { return sampleCount; }
    public void setSampleCount(int sampleCount) { this.sampleCount = sampleCount; }

    public Double getAccuracy() { return accuracy; }
    public void setAccuracy(Double accuracy) { this.accuracy = accuracy; }

    public Double getPrecisionMacro() { return precisionMacro; }
    public void setPrecisionMacro(Double precisionMacro) { this.precisionMacro = precisionMacro; }

    public Double getRecallMacro() { return recallMacro; }
    public void setRecallMacro(Double recallMacro) { this.recallMacro = recallMacro; }

    public Double getMacroF1() { return macroF1; }
    public void setMacroF1(Double macroF1) { this.macroF1 = macroF1; }

    public String getMetricsJson() { return metricsJson; }
    public void setMetricsJson(String metricsJson) { this.metricsJson = metricsJson; }

    public LocalDateTime getEvaluatedAt() { return evaluatedAt; }
    public void setEvaluatedAt(LocalDateTime evaluatedAt) { this.evaluatedAt = evaluatedAt; }
}
