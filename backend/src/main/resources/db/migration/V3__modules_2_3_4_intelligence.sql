-- ====================================================================
-- V3: Modules 2, 3, 4 — Expense Predictions & Personalized Anomaly Alerts
-- ====================================================================

CREATE TABLE IF NOT EXISTS anomaly_alerts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    transaction_id BIGINT,
    category VARCHAR(255),
    merchant_name VARCHAR(255),
    anomaly_type VARCHAR(80) NOT NULL,
    severity VARCHAR(20) NOT NULL,
    expected_min DECIMAL(19, 8) NOT NULL,
    expected_max DECIMAL(19, 8) NOT NULL,
    actual_amount DECIMAL(19, 8) NOT NULL,
    anomaly_score DOUBLE NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    suggested_action VARCHAR(1000) NOT NULL,
    classification_note VARCHAR(100) NOT NULL DEFAULT 'UNUSUAL_ACTIVITY_NOT_CONFIRMED_FRAUD',
    acknowledged BOOLEAN NOT NULL DEFAULT FALSE,
    detected_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_anomaly_user_ack ON anomaly_alerts (username, acknowledged);

CREATE TABLE IF NOT EXISTS expense_predictions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    target_month VARCHAR(20) NOT NULL,
    selected_model VARCHAR(100) NOT NULL,
    data_sufficiency VARCHAR(60) NOT NULL,
    predicted_variable_expense DECIMAL(19, 8) NOT NULL,
    recurring_commitments DECIMAL(19, 8) NOT NULL,
    predicted_total_expense DECIMAL(19, 8) NOT NULL,
    expected_income DECIMAL(19, 8) NOT NULL,
    expected_savings DECIMAL(19, 8) NOT NULL,
    ci_low DECIMAL(19, 8) NOT NULL,
    ci_high DECIMAL(19, 8) NOT NULL,
    details_json TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_exp_pred_user_month ON expense_predictions (username, target_month);
