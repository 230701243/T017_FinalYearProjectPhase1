-- ====================================================================
-- V2: Schema sync (from V1 drift) + Module 1 AI Categorization tables
-- Compatible with MySQL 8+ and H2 MODE=MySQL
-- ====================================================================

-- 1. Sync columns missed in V1 (safe additive statements for MySQL)
ALTER TABLE incomes ADD COLUMN IF NOT EXISTS source VARCHAR(100) NOT NULL DEFAULT 'Other';
ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS due_day INT;
ALTER TABLE currency_configs ADD COLUMN IF NOT EXISTS country_code VARCHAR(10) NOT NULL DEFAULT 'US';
ALTER TABLE currency_configs ADD COLUMN IF NOT EXISTS created_at TIMESTAMP NULL;

-- 2. Module 1 columns on transactions & incomes
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS merchant_name VARCHAR(255);
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS prediction_confidence DOUBLE;
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS needs_confirmation BOOLEAN DEFAULT FALSE;
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS ml_model_used VARCHAR(100);

ALTER TABLE incomes ADD COLUMN IF NOT EXISTS merchant_name VARCHAR(255);
ALTER TABLE incomes ADD COLUMN IF NOT EXISTS prediction_confidence DOUBLE;
ALTER TABLE incomes ADD COLUMN IF NOT EXISTS needs_confirmation BOOLEAN DEFAULT FALSE;
ALTER TABLE incomes ADD COLUMN IF NOT EXISTS ml_model_used VARCHAR(100);

-- 3. User-defined categorization rules
CREATE TABLE IF NOT EXISTS user_category_rules (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    rule_name VARCHAR(255) NOT NULL,
    pattern VARCHAR(500) NOT NULL,
    match_type VARCHAR(30) NOT NULL DEFAULT 'CONTAINS',
    target_category VARCHAR(255) NOT NULL,
    transaction_type VARCHAR(20) NOT NULL DEFAULT 'EXPENSE',
    min_amount DECIMAL(19, 8),
    max_amount DECIMAL(19, 8),
    priority INT NOT NULL DEFAULT 10,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_ucr_username ON user_category_rules (username);

-- 4. Learned per-user merchant -> category mappings
CREATE TABLE IF NOT EXISTS merchant_category_mappings (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    normalized_merchant VARCHAR(255) NOT NULL,
    display_merchant VARCHAR(255) NOT NULL,
    category VARCHAR(255) NOT NULL,
    transaction_type VARCHAR(20) NOT NULL DEFAULT 'EXPENSE',
    confirmation_count INT NOT NULL DEFAULT 1,
    last_used_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_mcm_user_merch_type UNIQUE (username, normalized_merchant, transaction_type)
);

CREATE INDEX IF NOT EXISTS idx_mcm_username ON merchant_category_mappings (username);

-- 5. Recorded ML model evaluation experiments
CREATE TABLE IF NOT EXISTS ml_model_evaluations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    task_type VARCHAR(50) NOT NULL,
    transaction_type VARCHAR(20) NOT NULL,
    model_name VARCHAR(100) NOT NULL,
    dataset_type VARCHAR(50) NOT NULL,
    sample_count INT NOT NULL,
    accuracy DOUBLE,
    precision_macro DOUBLE,
    recall_macro DOUBLE,
    macro_f1 DOUBLE,
    metrics_json TEXT,
    evaluated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_mme_username_task ON ml_model_evaluations (username, task_type);
