"""
Reproducible Research Evaluation Runner (Module 17).

Executes real scikit-learn & SHAP experiments across all ML modules and writes:
1. ml-service/artifacts/research_experiments.json
2. docs/RESEARCH_EVALUATION_REPORT.md

Every metric is computed directly from code execution (never fabricated).
All benchmark datasets are explicitly labeled SYNTHETIC_BENCHMARK where real
multi-user labelled histories are absent.
"""

from __future__ import annotations

import json
from datetime import datetime, timezone
from pathlib import Path

from ml.anomaly_detector import evaluate_anomaly_detectors
from ml.behaviour_learner import evaluate_clustering_models
from ml.categorizer import evaluate_models
from ml.explainer import (
    explain_categorization_prediction,
    run_categorization_ablation_study,
)
from ml.forecaster import evaluate_forecasting_models


def main() -> None:
    root = Path(__file__).resolve().parent.parent
    artifacts_dir = Path(__file__).resolve().parent / "artifacts"
    artifacts_dir.mkdir(parents=True, exist_ok=True)
    docs_dir = root / "docs"
    docs_dir.mkdir(parents=True, exist_ok=True)

    cat_exp = evaluate_models(transaction_type="EXPENSE", user_training_examples=[])
    cat_ablation = run_categorization_ablation_study(transaction_type="EXPENSE")
    fc_bench = evaluate_forecasting_models(transactions=[])
    anom_bench = evaluate_anomaly_detectors()
    clust_bench = evaluate_clustering_models()
    shap_sample = explain_categorization_prediction(
        description="Swiggy dinner biryani delivery",
        merchant_name="swiggy",
        amount=14.5,
        transaction_type="EXPENSE",
    )

    bundle = {
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
        "categorization": cat_exp,
        "categorization_ablation": cat_ablation,
        "forecasting": fc_bench,
        "anomaly_detection": anom_bench,
        "behaviour_clustering": clust_bench,
        "shap_verification": {
            "model_type": shap_sample["model_type"],
            "shap_explainer": shap_sample["shap_explainer"],
            "predicted_category": shap_sample["predicted_category"],
            "confidence": shap_sample["confidence"],
            "top_local_contributions": shap_sample["local_contributions"][:5],
        },
    }

    (artifacts_dir / "research_experiments.json").write_text(
        json.dumps(bundle, indent=2), encoding="utf-8"
    )

    lines = [
        "# Research-Level Model Evaluation Report",
        "",
        f"**Generated (UTC):** `{bundle['generated_at_utc']}`",
        "",
        "> **Disclosure:** Where multi-user labeled longitudinal real-world datasets are not bundled in the repository, experiments run on deterministic, reproducible synthetic benchmarks (`dataset_type = SYNTHETIC_BENCHMARK`). Live user predictions automatically switch to `USER_HISTORY` / `HYBRID_USER_AND_SEED` once sufficient user records exist.",
        "",
        "## 1. Expense Categorization Model Comparison",
        f"- **Dataset Type:** `{cat_exp['dataset_type']}` (`{cat_exp['total_samples']}` samples: `{cat_exp['train_samples']}` train / `{cat_exp['test_samples']}` stratified test)",
        f"- **Best Model (Macro F1):** `{cat_exp['best_model']}`",
        "",
        "| Model | Accuracy | Macro Precision | Macro Recall | Macro F1 |",
        "| --- | ---: | ---: | ---: | ---: |",
    ]
    for m in cat_exp["models"]:
        lines.append(
            f"| {m['model_name']} | {m['accuracy']:.4f} | {m['precision_macro']:.4f} | {m['recall_macro']:.4f} | {m['macro_f1']:.4f} |"
        )

    lines.extend([
        "",
        "## 2. Feature Ablation Study (Categorization — Logistic Regression)",
        f"- **Dataset Type:** `{cat_ablation['dataset_type']}`",
        "",
        "| Feature Configuration | Accuracy | Macro F1 |",
        "| --- | ---: | ---: |",
    ])
    for row in cat_ablation["results"]:
        lines.append(f"| {row['configuration']} | {row['accuracy']:.4f} | {row['macro_f1']:.4f} |")

    lines.extend([
        "",
        "## 3. Chronological Expense Forecasting Comparison (No Future Leakage)",
        f"- **Dataset Type:** `{fc_bench['dataset_type']}` (`{fc_bench['train_months']}` train months / `{fc_bench['test_months']}` holdout test months)",
        f"- **Best Model (MAE):** `{fc_bench['best_model']}`",
        "",
        "| Model | MAE | RMSE | MAPE (%) |",
        "| --- | ---: | ---: | ---: |",
    ])
    for m in fc_bench["models"]:
        mape_str = f"{m['mape']:.2f}" if m["mape"] is not None else "N/A"
        lines.append(f"| {m['model_name']} | {m['mae']:.2f} | {m['rmse']:.2f} | {mape_str} |")

    lines.extend([
        "",
        "## 4. Personalized Anomaly Detection Benchmark",
        f"- **Dataset Type:** `{anom_bench['dataset_type']}` (`{anom_bench['total_samples']}` samples, `{anom_bench['anomaly_count']}` labeled outliers)",
        f"- **Best Detector (F1):** `{anom_bench['best_model']}`",
        "",
        "| Detector | Precision | Recall | F1-Score | False Positive Rate |",
        "| --- | ---: | ---: | ---: | ---: |",
    ])
    for m in anom_bench["models"]:
        lines.append(
            f"| {m['model_name']} | {m['precision']:.4f} | {m['recall']:.4f} | {m['f1_score']:.4f} | {m['false_positive_rate']:.4f} |"
        )

    lines.extend([
        "",
        "## 5. K-Means Behavioural Clustering Evaluation",
        f"- **Dataset Type:** `{clust_bench['dataset_type']}` (`{clust_bench['total_profiles']}` profiles)",
        f"- **Optimal k:** `{clust_bench['best_k']}` (Silhouette Score: `{clust_bench['best_silhouette_score']:.4f}`)",
        "",
        "| Clusters (k) | Silhouette Score | Inertia |",
        "| ---: | ---: | ---: |",
    ])
    for k in clust_bench["k_sweep"]:
        lines.append(f"| {k['k']} | {k['silhouette_score']:.4f} | {k['inertia']:.2f} |")

    lines.extend([
        "",
        "## 6. SHAP Explainability Verification",
        f"- **Explainer:** `{shap_sample['shap_explainer']}` on `{shap_sample['model_type']}`",
        f"- **Sample Input:** `Swiggy dinner biryani delivery` → Predicted `{shap_sample['predicted_category']}` (confidence `{shap_sample['confidence']:.4f}`)",
        f"- **Top SHAP Drivers:** `{', '.join(c['feature'] + ' (' + str(c['shap_value']) + ')' for c in shap_sample['local_contributions'][:4])}`",
        "",
        "## 7. Known Limitations",
        "- Cold-start categorization and forecasting benchmarks rely on synthetic seed data until a user accumulates sufficient personal labeled transactions and >= 6 months of expenditure history.",
        "- Receipt image OCR without an active Vision LLM key or local Tesseract installation prompts the user to verify/enter fields manually in the preview table rather than guessing values.",
        "- Financial Resilience Score (0-100) and Crisis Early-Warning Score are transparent, deterministic heuristic indicators—not credit scores or actuarially calibrated probabilities.",
    ])

    (docs_dir / "RESEARCH_EVALUATION_REPORT.md").write_text("\n".join(lines), encoding="utf-8")
    print("Generated research_experiments.json and docs/RESEARCH_EVALUATION_REPORT.md")


if __name__ == "__main__":
    main()
