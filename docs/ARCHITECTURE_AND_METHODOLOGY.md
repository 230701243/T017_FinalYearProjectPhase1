# Architecture & Methodology — AI-Powered Personal Financial Intelligence and Autonomous Decision Support System

## 1. System Architecture

```
React.js Frontend (Vite + Chart.js + i18next)
        │  JWT Bearer Auth (/api/* proxy -> :8080)
        ▼
Spring Boot 3.2 REST API (:8080)
  ├── SecurityConfig + JwtAuthFilter (User-level tenant isolation)
  ├── Financial Core (ExpenseController, IncomeController, SavingsGoalController, SubscriptionController)
  ├── CategoryService (5-tier personalized categorization + rule/merchant persistence)
  ├── FinancialIntelligenceService (Forecasting, Anomaly Sync, Early Warning, Behaviour, SHAP bridge)
  ├── DigitalTwinAndResilienceService (Isolated Digital Twin, What-If Simulator, Resilience 0-100, Counterfactuals)
  ├── RecurringPaymentIntelligenceService (Cycle detection, price hikes, redundancy, read-only advisory)
  ├── DocumentImportService (CSV, OpenPDF statement extraction, Vision OCR preview + duplicate protection)
  ├── FinancialToolsService + IntelligentAssistantService (10 verified tools + anonymized Gemini orchestration)
  ├── Relational DB (H2 MySQL-mode / MySQL via JPA + SQL migrations V1..V5) & MongoDB (User profiles)
  └── PythonMlClientService ──▶ FastAPI ML & SHAP Microservice (:8001)
                                  ├── ml/categorizer.py (NB, LogReg, LinearSVC, RandomForest + confidence gating)
                                  ├── ml/forecaster.py (Chronological walk-forward, HistoricalAvg, LR, RF, GB)
                                  ├── ml/anomaly_detector.py (IsolationForest + per-user Median/MAD)
                                  ├── ml/optimizer.py (SciPy HiGHS constrained counterfactual LP)
                                  ├── ml/behaviour_learner.py (K-Means + Jensen-Shannon concept drift)
                                  └── ml/explainer.py (SHAP LinearExplainer & TreeExplainer + ablation)
```

## 2. Core Methodologies

1. **5-Tier Personalized Categorization (`CategoryService` + `ml/categorizer.py`)**:
   Manual User Selection → User-Defined Custom Rules (`user_category_rules`) → Learned Merchant Memory (`merchant_category_mappings`) → Built-in Multilingual Keyword Dictionary → Python ML Pipeline (TF-IDF word/char + log-amount + calendar + user priors). Predictions below `0.65` confidence set `needsConfirmation = true` so uncertain predictions are never silently accepted.
2. **Chronological Forecasting (`ml/forecaster.py`)**:
   Uses strictly past lags (`t-1`, `t-2`, 3-month rolling mean, cyclical month encoding) with chronological holdout splitting to prevent future data leakage. Evaluates Historical Average baseline, Linear Regression, Random Forest, and Gradient Boosting using MAE, RMSE, and MAPE.
3. **Personalized Anomaly Detection (`ml/anomaly_detector.py`)**:
   Learns each user's per-category Median/MAD baseline plus Isolation Forest on behavioral features. Detects unusual high transactions, first-time high-value merchants, repeated 48h charges, recurring price hikes, and monthly category spikes. Strictly classifies outputs as `UNUSUAL_ACTIVITY_NOT_CONFIRMED_FRAUD`.
4. **Financial Resilience Score (`DigitalTwinAndResilienceService`)**:
   Transparent weighted formula (0–100): Savings Rate (25) + Emergency Reserve (25) + Income Stability (15) + Expense Volatility (15) + Recurring Commitments (10) + Cash-Flow Consistency (10), with optional Debt-to-Income adjustment when provided.
5. **Digital Twin & Counterfactual LP (`DigitalTwinAndResilienceService` + `ml/optimizer.py`)**:
   Simulates hypothetical income, category percentage, rent, subscription, and one-off shock changes on an isolated read-only state without mutating real DB transactions. Counterfactual planning solves a bounded linear program minimizing discomfort weights subject to realistic category reduction caps.
6. **SHAP Explainability & Tool-Grounded Gemini Assistant**:
   `shap.LinearExplainer` and `shap.TreeExplainer` compute genuine local and global feature attributions. The Gemini assistant invokes 10 deterministic backend tools (`FinancialToolsService`), strips PII (username, email), and falls back cleanly to a verified numerical summary when offline.
