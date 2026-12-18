# Research-Level Model Evaluation Report

**Generated (UTC):** `2026-12-18T13:28:42.818710+00:00`

> **Disclosure:** Where multi-user labeled longitudinal real-world datasets are not bundled in the repository, experiments run on deterministic, reproducible synthetic benchmarks (`dataset_type = SYNTHETIC_BENCHMARK`). Live user predictions automatically switch to `USER_HISTORY` / `HYBRID_USER_AND_SEED` once sufficient user records exist.

## 1. Expense Categorization Model Comparison
- **Dataset Type:** `SYNTHETIC_BENCHMARK` (`54` samples: `38` train / `16` stratified test)
- **Best Model (Macro F1):** `LogisticRegression`

| Model | Accuracy | Macro Precision | Macro Recall | Macro F1 |
| --- | ---: | ---: | ---: | ---: |
| LogisticRegression | 0.5000 | 0.4815 | 0.5000 | 0.4741 |
| NaiveBayes | 0.4375 | 0.3862 | 0.4444 | 0.3537 |
| RandomForest | 0.4375 | 0.3889 | 0.4444 | 0.3481 |
| SVM | 0.3750 | 0.3889 | 0.3333 | 0.3370 |

## 2. Feature Ablation Study (Categorization — Logistic Regression)
- **Dataset Type:** `SYNTHETIC_BENCHMARK`

| Feature Configuration | Accuracy | Macro F1 |
| --- | ---: | ---: |
| FullPipeline (Word + Char + Numeric + Merchant) | 0.5000 | 0.4741 |
| TextOnly (Word + Char, No Numeric) | 0.4375 | 0.3704 |
| WordUnigramOnly (Baseline Text) | 0.4375 | 0.3704 |

## 3. Chronological Expense Forecasting Comparison (No Future Leakage)
- **Dataset Type:** `SYNTHETIC_BENCHMARK` (`18` train months / `6` holdout test months)
- **Best Model (MAE):** `LinearRegression`

| Model | MAE | RMSE | MAPE (%) |
| --- | ---: | ---: | ---: |
| LinearRegression | 27.28 | 32.69 | 2.80 |
| RandomForest | 44.30 | 51.80 | 4.41 |
| GradientBoosting | 50.52 | 54.26 | 5.08 |
| HistoricalAverage | 77.63 | 90.69 | 7.61 |

## 4. Personalized Anomaly Detection Benchmark
- **Dataset Type:** `SYNTHETIC_BENCHMARK` (`100` samples, `10` labeled outliers)
- **Best Detector (F1):** `RobustZScore`

| Detector | Precision | Recall | F1-Score | False Positive Rate |
| --- | ---: | ---: | ---: | ---: |
| RobustZScore | 1.0000 | 1.0000 | 1.0000 | 0.0000 |
| HybridIsolationForestAndMAD | 0.8889 | 0.8000 | 0.8421 | 0.0111 |
| IsolationForest | 0.8000 | 0.8000 | 0.8000 | 0.0222 |

## 5. K-Means Behavioural Clustering Evaluation
- **Dataset Type:** `SYNTHETIC_BENCHMARK` (`90` profiles)
- **Optimal k:** `4` (Silhouette Score: `0.5785`)

| Clusters (k) | Silhouette Score | Inertia |
| ---: | ---: | ---: |
| 2 | 0.3938 | 277.20 |
| 3 | 0.5431 | 127.65 |
| 4 | 0.5785 | 77.87 |
| 5 | 0.4528 | 66.46 |
| 6 | 0.4014 | 61.22 |

## 6. SHAP Explainability Verification
- **Explainer:** `shap.LinearExplainer` on `LogisticRegression`
- **Sample Input:** `Swiggy dinner biryani delivery` → Predicted `Food & Dining` (confidence `0.3926`)
- **Top SHAP Drivers:** `word:swiggy (0.2742), day_of_month (-0.246), word:swiggy swiggy (0.1785), log_amount (0.1167)`

## 7. Known Limitations
- Cold-start categorization and forecasting benchmarks rely on synthetic seed data until a user accumulates sufficient personal labeled transactions and >= 6 months of expenditure history.
- Receipt image OCR without an active Vision LLM key or local Tesseract installation prompts the user to verify/enter fields manually in the preview table rather than guessing values.
- Financial Resilience Score (0-100) and Crisis Early-Warning Score are transparent, deterministic heuristic indicators—not credit scores or actuarially calibrated probabilities.