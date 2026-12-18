package com.financeapp.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "user_behaviour_profiles")
public class UserBehaviourProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String username;

    @Column(name = "analytical_pattern", nullable = false)
    private String analyticalPattern;

    @Column(name = "analytical_description", nullable = false, length = 1000)
    private String analyticalDescription;

    @Column(name = "kmeans_cluster_id", nullable = false)
    private int kmeansClusterId;

    @Column(name = "cohort_silhouette_score")
    private Double cohortSilhouetteScore;

    @Column(name = "drift_status", nullable = false, length = 80)
    private String driftStatus;

    @Column(name = "drift_detected", nullable = false)
    private boolean driftDetected = false;

    @Lob
    @Column(name = "details_json", columnDefinition = "TEXT")
    private String detailsJson;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getAnalyticalPattern() { return analyticalPattern; }
    public void setAnalyticalPattern(String analyticalPattern) { this.analyticalPattern = analyticalPattern; }
    public String getAnalyticalDescription() { return analyticalDescription; }
    public void setAnalyticalDescription(String analyticalDescription) { this.analyticalDescription = analyticalDescription; }
    public int getKmeansClusterId() { return kmeansClusterId; }
    public void setKmeansClusterId(int kmeansClusterId) { this.kmeansClusterId = kmeansClusterId; }
    public Double getCohortSilhouetteScore() { return cohortSilhouetteScore; }
    public void setCohortSilhouetteScore(Double cohortSilhouetteScore) { this.cohortSilhouetteScore = cohortSilhouetteScore; }
    public String getDriftStatus() { return driftStatus; }
    public void setDriftStatus(String driftStatus) { this.driftStatus = driftStatus; }
    public boolean isDriftDetected() { return driftDetected; }
    public void setDriftDetected(boolean driftDetected) { this.driftDetected = driftDetected; }
    public String getDetailsJson() { return detailsJson; }
    public void setDetailsJson(String detailsJson) { this.detailsJson = detailsJson; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
