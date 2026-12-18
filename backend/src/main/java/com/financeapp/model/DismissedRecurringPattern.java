package com.financeapp.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(
    name = "dismissed_recurring_patterns",
    uniqueConstraints = @UniqueConstraint(name = "uk_drp_user_merch", columnNames = {"username", "normalized_merchant"})
)
public class DismissedRecurringPattern {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String username;

    @Column(name = "normalized_merchant", nullable = false)
    private String normalizedMerchant;

    @Column(name = "dismissed_at", nullable = false, updatable = false)
    private LocalDateTime dismissedAt;

    @PrePersist
    protected void onCreate() {
        if (dismissedAt == null) dismissedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getNormalizedMerchant() { return normalizedMerchant; }
    public void setNormalizedMerchant(String normalizedMerchant) { this.normalizedMerchant = normalizedMerchant; }
    public LocalDateTime getDismissedAt() { return dismissedAt; }
    public void setDismissedAt(LocalDateTime dismissedAt) { this.dismissedAt = dismissedAt; }
}
