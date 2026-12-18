"""
Module 7 & Module 17: Explainable AI (SHAP) & Feature Ablation Studies.

Computes genuine SHAP (SHapley Additive exPlanations) values using the `shap`
library on actually trained scikit-learn models:
- Categorization: LinearExplainer / TreeExplainer over combined TF-IDF + numeric features
- Forecasting: LinearExplainer / TreeExplainer over chronological lag/calendar features
- Anomaly Detection: TreeExplainer over fitted IsolationForest behavioral features
- Ablation Study: Evaluates categorization Macro-F1 across feature subsets

Never fabricates SHAP explanations when training data or models are insufficient.
"""

from __future__ import annotations

import math
from collections import defaultdict
from datetime import datetime
from typing import Any, Dict, List, Optional

import numpy as np
import shap
from sklearn.ensemble import IsolationForest, RandomForestClassifier, RandomForestRegressor
from sklearn.linear_model import LinearRegression, LogisticRegression
from sklearn.metrics import accuracy_score, f1_score
from sklearn.model_selection import train_test_split

from ml.categorizer import (
    EXPENSE_CATEGORIES,
    INCOME_CATEGORIES,
    TransactionNumericFeatures,
    TransactionTextSelector,
    _build_feature_union,
    get_synthetic_seed_corpus,
    preprocess_text,
)
from ml.forecaster import _build_lag_features, _build_month_sequence, _month_key


def explain_categorization_prediction(
    description: str,
    merchant_name: Optional[str] = None,
    amount: float = 0.0,
    transaction_date: Optional[str] = None,
    transaction_type: str = "EXPENSE",
    user_training_examples: Optional[List[Dict[str, Any]]] = None,
) -> Dict[str, Any]:
    """
    Fit a LogisticRegression categorization pipeline and compute exact SHAP values
    (shap.LinearExplainer) for both global feature importance and the local prediction.
    """
    tx_type = transaction_type.upper() if transaction_type else "EXPENSE"
    allowed = INCOME_CATEGORIES if tx_type == "INCOME" else EXPENSE_CATEGORIES
    valid_user = [
        r for r in (user_training_examples or [])
        if r.get("category") in allowed and str(r.get("description") or "").strip()
    ]
    seeds = get_synthetic_seed_corpus(tx_type)
    training_rows = list(seeds) + (list(valid_user) * 3)
    dataset_basis = "HYBRID_USER_AND_SEED" if valid_user else "COLD_START_SEED"

    featurizer = _build_feature_union(allowed)
    X_train_sparse = featurizer.fit_transform(training_rows)
    X_train = X_train_sparse.toarray() if hasattr(X_train_sparse, "toarray") else np.asarray(X_train_sparse)
    y_train = [r["category"] for r in training_rows]

    clf = LogisticRegression(max_iter=1500, class_weight="balanced", C=2.0, random_state=42)
    clf.fit(X_train, y_train)

    candidate = {
        "description": description,
        "merchant_name": merchant_name or "",
        "amount": float(amount or 0.0),
        "transaction_date": transaction_date or datetime.utcnow().isoformat(),
        "previous_category": "",
        "user_category_history": {},
    }
    X_cand_sparse = featurizer.transform([candidate])
    X_cand = X_cand_sparse.toarray() if hasattr(X_cand_sparse, "toarray") else np.asarray(X_cand_sparse)

    probs = clf.predict_proba(X_cand)[0]
    classes = list(clf.classes_)
    pred_idx = int(np.argmax(probs))
    pred_cat = classes[pred_idx]
    confidence = float(probs[pred_idx])

    # Build human-readable feature names aligned with FeatureUnion columns
    feature_names: List[str] = []
    for name, trans in featurizer.transformer_list:
        if name in ("word_tfidf", "char_tfidf"):
            tfidf = trans.named_steps["tfidf"]
            prefix = "word:" if name == "word_tfidf" else "char:"
            feature_names.extend([f"{prefix}{f}" for f in tfidf.get_feature_names_out()])
        else:
            num_labels = ["log_amount", "day_of_week", "day_of_month", "is_weekend"]
            num_labels.extend([f"prev_cat={c}" for c in allowed])
            num_labels.extend([f"user_prior={c}" for c in allowed])
            feature_names.extend(num_labels)

    # Real SHAP LinearExplainer
    explainer = shap.LinearExplainer(clf, X_train, feature_perturbation="interventional")
    shap_vals = explainer.shap_values(X_cand)

    # shap_values shape can be (n_samples, n_features, n_classes) or list of (n_samples, n_features)
    if isinstance(shap_vals, list):
        local_shap = np.asarray(shap_vals[pred_idx][0], dtype=np.float64)
        base_val = float(explainer.expected_value[pred_idx]) if isinstance(explainer.expected_value, (list, np.ndarray)) else float(explainer.expected_value)
    elif shap_vals.ndim == 3:
        local_shap = np.asarray(shap_vals[0, :, pred_idx], dtype=np.float64)
        base_val = float(explainer.expected_value[pred_idx])
    else:
        local_shap = np.asarray(shap_vals[0], dtype=np.float64)
        base_val = float(explainer.expected_value)

    # Keep active/meaningful local SHAP contributions (top 8 by magnitude)
    nz_indices = np.where((np.abs(local_shap) > 1e-4))[0]
    ranked_local = sorted(nz_indices, key=lambda idx: abs(local_shap[idx]), reverse=True)[:8]
    local_contributions = [
        {
            "feature": feature_names[idx] if idx < len(feature_names) else f"f_{idx}",
            "shap_value": round(float(local_shap[idx]), 4),
            "direction": "POSITIVE" if local_shap[idx] >= 0 else "NEGATIVE",
            "feature_value": round(float(X_cand[0, idx]), 4),
        }
        for idx in ranked_local
    ]

    # Global SHAP summary across training sample subset
    sample_idx = np.linspace(0, len(X_train) - 1, min(30, len(X_train)), dtype=int)
    shap_global = explainer.shap_values(X_train[sample_idx])
    if isinstance(shap_global, list):
        mean_abs = np.mean([np.mean(np.abs(s), axis=0) for s in shap_global], axis=0)
    elif shap_global.ndim == 3:
        mean_abs = np.mean(np.abs(shap_global), axis=(0, 2))
    else:
        mean_abs = np.mean(np.abs(shap_global), axis=0)

    top_global_idx = np.argsort(mean_abs)[::-1][:10]
    global_importance = [
        {
            "feature": feature_names[int(idx)] if int(idx) < len(feature_names) else f"f_{int(idx)}",
            "mean_abs_shap": round(float(mean_abs[int(idx)]), 4),
        }
        for idx in top_global_idx
        if mean_abs[int(idx)] > 1e-5
    ]

    pos_drivers = [c["feature"] for c in local_contributions if c["shap_value"] > 0][:3]
    summary = (
        f"Predicted '{pred_cat}' ({confidence * 100:.1f}% confidence) driven primarily by: "
        + (", ".join(pos_drivers) if pos_drivers else "overall category prior.")
    )

    return {
        "model_type": "LogisticRegression",
        "shap_explainer": "shap.LinearExplainer",
        "dataset_basis": dataset_basis,
        "predicted_category": pred_cat,
        "confidence": round(confidence, 4),
        "base_value": round(base_val, 4),
        "local_contributions": local_contributions,
        "global_importance": global_importance,
        "natural_language_summary": summary,
    }


def explain_forecast_drivers(transactions: List[Dict[str, Any]]) -> Dict[str, Any]:
    """
    Fit a RandomForestRegressor / LinearRegression on chronological lag features (when >= 6 months exist)
    and compute real SHAP TreeExplainer / LinearExplainer attributions explaining next-month forecast drivers.
    """
    monthly_totals: Dict[str, float] = defaultdict(float)
    for tx in transactions:
        mk = _month_key(tx.get("created_at") or tx.get("transaction_date"))
        if mk:
            monthly_totals[mk] += max(0.0, float(tx.get("amount") or 0.0))

    if len(monthly_totals) < 6:
        return {
            "status": "INSUFFICIENT_HISTORY_FOR_SHAP_FORECAST",
            "months_observed": len(monthly_totals),
            "required_months": 6,
            "local_contributions": [],
            "global_importance": [],
            "natural_language_summary": (
                f"SHAP forecast attribution requires at least 6 months of expenditure history "
                f"(currently {len(monthly_totals)} month(s) observed)."
            ),
        }

    months = _build_month_sequence(monthly_totals)
    values = [round(monthly_totals.get(m, 0.0), 2) for m in months]
    X_all, y_all = _build_lag_features(values, months)
    X_train, y_train = X_all[1:], y_all[1:]

    feature_names = [
        "time_trend_index",
        "previous_month_spend",
        "two_months_ago_spend",
        "rolling_3m_average",
        "seasonality_sin",
        "seasonality_cos",
    ]

    rf = RandomForestRegressor(n_estimators=80, max_depth=4, random_state=42, n_jobs=1)
    rf.fit(X_train, y_train)

    next_idx = len(values)
    next_month_num = (int(months[-1].split("-")[1]) % 12) + 1
    X_next = np.asarray([[
        float(next_idx),
        values[-1],
        values[-2],
        float(np.mean(values[-3:])),
        math.sin(2.0 * math.pi * next_month_num / 12.0),
        math.cos(2.0 * math.pi * next_month_num / 12.0),
    ]], dtype=np.float64)

    pred_val = float(rf.predict(X_next)[0])
    explainer = shap.TreeExplainer(rf)
    shap_next = np.asarray(explainer.shap_values(X_next)[0], dtype=np.float64)
    shap_train = np.asarray(explainer.shap_values(X_train), dtype=np.float64)
    base_val = float(np.asarray(explainer.expected_value).ravel()[0])

    local_contributions = [
        {
            "feature": feature_names[i],
            "shap_value": round(float(shap_next[i]), 2),
            "direction": "POSITIVE" if shap_next[i] >= 0 else "NEGATIVE",
            "feature_value": round(float(X_next[0, i]), 2),
        }
        for i in np.argsort(np.abs(shap_next))[::-1]
    ]

    mean_abs = np.mean(np.abs(shap_train), axis=0)
    global_importance = [
        {
            "feature": feature_names[i],
            "mean_abs_shap": round(float(mean_abs[i]), 2),
        }
        for i in np.argsort(mean_abs)[::-1]
    ]

    top = local_contributions[0]
    direction_word = "increases" if top["shap_value"] >= 0 else "reduces"
    summary = (
        f"Next month predicted variable spend ({pred_val:.2f}) vs historical baseline ({base_val:.2f}): "
        f"largest driver '{top['feature']}' {direction_word} the forecast by {abs(top['shap_value']):.2f}."
    )

    return {
        "status": "OK",
        "model_type": "RandomForestRegressor",
        "shap_explainer": "shap.TreeExplainer",
        "months_observed": len(values),
        "predicted_value": round(pred_val, 2),
        "base_value": round(base_val, 2),
        "local_contributions": local_contributions,
        "global_importance": global_importance,
        "natural_language_summary": summary,
    }


def explain_anomaly_transaction(
    transactions: List[Dict[str, Any]],
    target_transaction_id: Optional[int] = None,
) -> Dict[str, Any]:
    """
    Fit IsolationForest on the user's transactions (>= 10 required) and compute genuine
    shap.TreeExplainer feature contributions explaining why the target transaction was flagged.
    """
    if len(transactions) < 10:
        return {
            "status": "INSUFFICIENT_HISTORY_FOR_SHAP_ANOMALY",
            "transactions_observed": len(transactions),
            "required_transactions": 10,
            "local_contributions": [],
            "global_importance": [],
            "natural_language_summary": (
                f"IsolationForest SHAP explanation requires at least 10 transactions "
                f"(currently {len(transactions)})."
            ),
        }

    # Compute per-category median/MAD and merchant counts
    cat_vals: Dict[str, List[float]] = defaultdict(list)
    merch_counts: Dict[str, int] = defaultdict(int)
    all_vals: List[float] = []
    for tx in transactions:
        amt = max(0.0, float(tx.get("amount") or 0.0))
        cat = str(tx.get("category") or "Uncategorized")
        merch = str(tx.get("merchant_name") or tx.get("description") or "unknown").strip().lower()
        cat_vals[cat].append(amt)
        merch_counts[merch] += 1
        all_vals.append(amt)

    def _med_scale(vals: List[float]) -> tuple[float, float]:
        arr = np.asarray(vals, dtype=np.float64)
        med = float(np.median(arr))
        mad = float(np.median(np.abs(arr - med)))
        return med, max(1.4826 * mad, max(1.0, med * 0.20))

    g_med, g_scale = _med_scale(all_vals)
    c_stats = {c: _med_scale(v) if len(v) >= 3 else (g_med, g_scale) for c, v in cat_vals.items()}

    feature_names = [
        "log_amount",
        "category_z_score",
        "global_z_score",
        "day_of_week",
        "hour_of_day",
        "log_merchant_frequency",
    ]
    rows: List[List[float]] = []
    tx_ids: List[Any] = []
    for tx in transactions:
        amt = max(0.0, float(tx.get("amount") or 0.0))
        cat = str(tx.get("category") or "Uncategorized")
        merch = str(tx.get("merchant_name") or tx.get("description") or "unknown").strip().lower()
        c_med, c_scale = c_stats[cat]
        raw_dt = tx.get("created_at") or tx.get("transaction_date")
        try:
            dt = datetime.fromisoformat(str(raw_dt).replace("Z", "+00:00")).replace(tzinfo=None)
        except Exception:
            dt = datetime.utcnow()
        rows.append([
            math.log1p(amt),
            (amt - c_med) / c_scale,
            (amt - g_med) / g_scale,
            float(dt.weekday()),
            float(dt.hour),
            math.log1p(merch_counts[merch]),
        ])
        tx_ids.append(tx.get("id"))

    X = np.asarray(rows, dtype=np.float64)
    iso = IsolationForest(contamination=0.08, random_state=42, n_estimators=100).fit(X)
    scores = -iso.decision_function(X)  # higher = more anomalous

    if target_transaction_id is not None and target_transaction_id in tx_ids:
        target_idx = tx_ids.index(target_transaction_id)
    else:
        target_idx = int(np.argmax(scores))

    explainer = shap.TreeExplainer(iso)
    shap_all = np.asarray(explainer.shap_values(X), dtype=np.float64)
    # Note: IsolationForest raw decision_function is higher=normal, lower=anomalous -> negate for anomaly push
    local_shap = -shap_all[target_idx]
    base_val = float(-np.asarray(explainer.expected_value).ravel()[0])

    local_contributions = [
        {
            "feature": feature_names[i],
            "shap_value": round(float(local_shap[i]), 4),
            "direction": "INCREASES_ANOMALY" if local_shap[i] >= 0 else "NORMALIZES",
            "feature_value": round(float(X[target_idx, i]), 3),
        }
        for i in np.argsort(np.abs(local_shap))[::-1]
    ]

    mean_abs = np.mean(np.abs(shap_all), axis=0)
    global_importance = [
        {"feature": feature_names[i], "mean_abs_shap": round(float(mean_abs[i]), 4)}
        for i in np.argsort(mean_abs)[::-1]
    ]

    top_feat = local_contributions[0]["feature"]
    return {
        "status": "OK",
        "model_type": "IsolationForest",
        "shap_explainer": "shap.TreeExplainer",
        "target_transaction_id": tx_ids[target_idx],
        "anomaly_score": round(float(scores[target_idx]), 4),
        "base_value": round(base_val, 4),
        "local_contributions": local_contributions,
        "global_importance": global_importance,
        "natural_language_summary": (
            f"Transaction #{tx_ids[target_idx]} anomaly score ({scores[target_idx]:.3f}) was driven most strongly by '{top_feat}'."
        ),
    }


def run_categorization_ablation_study(transaction_type: str = "EXPENSE") -> Dict[str, Any]:
    """
    Research-level ablation study measuring the real Accuracy and Macro-F1 impact
    of removing merchant weighting, numeric features, or character n-grams.
    """
    from sklearn.feature_extraction.text import TfidfVectorizer
    from sklearn.pipeline import FeatureUnion, Pipeline

    tx_type = transaction_type.upper() if transaction_type else "EXPENSE"
    allowed = INCOME_CATEGORIES if tx_type == "INCOME" else EXPENSE_CATEGORIES
    dataset = get_synthetic_seed_corpus(tx_type)
    y_all = [r["category"] for r in dataset]
    labels = sorted(list(set(y_all)))
    test_size = max(len(labels), int(round(len(dataset) * 0.30)))
    X_train, X_test, y_train, y_test = train_test_split(
        dataset, y_all, test_size=test_size, random_state=42, stratify=y_all
    )

    configs = {
        "FullPipeline (Word + Char + Numeric + Merchant)": _build_feature_union(allowed),
        "TextOnly (Word + Char, No Numeric)": FeatureUnion([
            ("word_tfidf", Pipeline([("sel", TransactionTextSelector()), ("t", TfidfVectorizer(ngram_range=(1, 2), max_features=1500))])),
            ("char_tfidf", Pipeline([("sel", TransactionTextSelector()), ("t", TfidfVectorizer(analyzer="char_wb", ngram_range=(3, 5), max_features=1500))])),
        ]),
        "WordUnigramOnly (Baseline Text)": Pipeline([
            ("sel", TransactionTextSelector()),
            ("t", TfidfVectorizer(ngram_range=(1, 1), max_features=1500)),
        ]),
    }

    rows: List[Dict[str, Any]] = []
    for label, feat in configs.items():
        pipe = Pipeline([("features", feat), ("clf", LogisticRegression(max_iter=1500, class_weight="balanced", C=2.0, random_state=42))])
        pipe.fit(X_train, y_train)
        preds = pipe.predict(X_test)
        rows.append({
            "configuration": label,
            "accuracy": round(float(accuracy_score(y_test, preds)), 4),
            "macro_f1": round(float(f1_score(y_test, preds, labels=labels, average="macro", zero_division=0)), 4),
        })

    return {
        "task_type": "ABLATION_STUDY_CATEGORIZATION",
        "dataset_type": "SYNTHETIC_BENCHMARK",
        "total_samples": len(dataset),
        "results": rows,
    }
