-- ====================================================================
-- V5: Modules 10 & 12 — Recurring Detection Dismissals & Behaviour Profiles
-- ====================================================================

CREATE TABLE IF NOT EXISTS dismissed_recurring_patterns (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    normalized_merchant VARCHAR(255) NOT NULL,
    dismissed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_drp_user_merch UNIQUE (username, normalized_merchant)
);

CREATE TABLE IF NOT EXISTS user_behaviour_profiles (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    analytical_pattern VARCHAR(255) NOT NULL,
    analytical_description VARCHAR(1000) NOT NULL,
    kmeans_cluster_id INT NOT NULL,
    cohort_silhouette_score DOUBLE,
    drift_status VARCHAR(80) NOT NULL,
    drift_detected BOOLEAN NOT NULL DEFAULT FALSE,
    details_json TEXT,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_ubp_username ON user_behaviour_profiles (username);
