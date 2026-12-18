-- ====================================================================
-- V4: Modules 5, 6, 8, 9 — Digital Twin Scenarios, Resilience History, Goal Priority
-- ====================================================================

ALTER TABLE savings_goals ADD COLUMN IF NOT EXISTS priority VARCHAR(20) NOT NULL DEFAULT 'MEDIUM';

CREATE TABLE IF NOT EXISTS financial_scenarios (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(1000),
    parameters_json TEXT NOT NULL,
    results_json TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_fs_username ON financial_scenarios (username);

CREATE TABLE IF NOT EXISTS financial_resilience_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    total_score DOUBLE NOT NULL,
    grade VARCHAR(30) NOT NULL,
    savings_rate_score DOUBLE NOT NULL,
    emergency_reserve_score DOUBLE NOT NULL,
    income_stability_score DOUBLE NOT NULL,
    expense_volatility_score DOUBLE NOT NULL,
    commitment_ratio_score DOUBLE NOT NULL,
    cash_flow_stability_score DOUBLE NOT NULL,
    debt_burden_included BOOLEAN NOT NULL DEFAULT FALSE,
    details_json TEXT,
    recorded_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_frh_username_date ON financial_resilience_history (username, recorded_at);
