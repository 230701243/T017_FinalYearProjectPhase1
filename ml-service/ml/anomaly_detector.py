"""
Module 3: Personalized Financial Anomaly Detection Engine.

Combines Isolation Forest with user-specific category baselines (median, MAD,
mean, std) to detect unusual spending without fixed global thresholds.
Explicitly distinguishes unusual activity from confirmed fraud.
"""

from __future__ import annotations

import math
from collections import defaultdict
from datetime import datetime
from typing import Any, Dict, List, Optional, Tuple

import numpy as np
from sklearn.ensemble import IsolationForest
from sklearn.metrics import f1_score, precision_score, recall_score

NON_FRAUD_NOTE = "UNUSUAL_ACTIVITY_NOT_CONFIRMED_FRAUD"


def _parse_dt(raw: Optional[str]) -> Optional[datetime]:
    if not raw:
        return None
    try:
        return datetime.fromisoformat(raw.replace("Z", "+00:00")).replace(tzinfo=None)
    except Exception:
        return None


def _robust_stats(values: List[float]) -> Dict[str, float]:
    arr = np.asarray(values, dtype=np.float64)
    med = float(np.median(arr))
    mad = float(np.median(np.abs(arr - med)))
    mean = float(np.mean(arr))
    std = float(np.std(arr))
    p95 = float(np.percentile(arr, 95))
    q1, q3 = float(np.percentile(arr, 25)), float(np.percentile(arr, 75))
    iqr = max(0.0, q3 - q1)
    # Robust scale: scaled MAD -> std-equivalent, fallback to std or 20% of median
    scale = max(1.4826 * mad, std, max(1.0, med * 0.20))
    upper_normal = max(med + 2.5 * scale, q3 + 1.5 * iqr, p95)
    lower_normal = max(0.0, med - 2.0 * scale)
    return {
        "count": len(values),
        "median": med,
        "mean": mean,
        "std": std,
        "mad": mad,
        "scale": scale,
        "lower_normal": lower_normal,
        "upper_normal": upper_normal,
    }


def detect_anomalies(transactions: List[Dict[str, Any]]) -> Dict[str, Any]:
    """
    Analyze a single user's transactions against their own baseline.
    Returns structured alerts and user baseline summary.
    """
    if not transactions:
        return {
            "alerts": [],
            "transactions_analyzed": 0,
            "data_sufficiency": "NO_DATA",
            "methodology_note": "No transactions available to learn user spending baseline.",
        }

    # Group history by category and merchant
    cat_amounts: Dict[str, List[float]] = defaultdict(list)
    merchant_counts: Dict[str, int] = defaultdict(int)
    merchant_txs: Dict[str, List[Tuple[datetime, float, Any]]] = defaultdict(list)
    cat_monthly: Dict[str, Dict[str, float]] = defaultdict(lambda: defaultdict(float))
    all_amounts: List[float] = []

    parsed_rows: List[Dict[str, Any]] = []
    for idx, tx in enumerate(transactions):
        amt = max(0.0, float(tx.get("amount") or 0.0))
        cat = str(tx.get("category") or "Uncategorized")
        merch = str(tx.get("merchant_name") or tx.get("description") or "unknown").strip().lower()
        dt = _parse_dt(tx.get("created_at") or tx.get("transaction_date")) or datetime.utcnow()
        ym = dt.strftime("%Y-%m")

        cat_amounts[cat].append(amt)
        all_amounts.append(amt)
        merchant_counts[merch] += 1
        merchant_txs[merch].append((dt, amt, tx.get("id")))
        cat_monthly[cat][ym] += amt

        parsed_rows.append({
            "idx": idx,
            "id": tx.get("id"),
            "amount": amt,
            "category": cat,
            "merchant": merch,
            "description": str(tx.get("description") or ""),
            "dt": dt,
            "ym": ym,
        })

    global_stats = _robust_stats(all_amounts)
    cat_stats = {
        cat: _robust_stats(vals) if len(vals) >= 3 else global_stats
        for cat, vals in cat_amounts.items()
    }

    # Fit Isolation Forest on user-specific behavioral features when >= 10 transactions exist
    iso_flags: Dict[int, Tuple[bool, float]] = {}
    if len(parsed_rows) >= 10:
        feat_rows: List[List[float]] = []
        for row in parsed_rows:
            st = cat_stats[row["category"]]
            z_cat = (row["amount"] - st["median"]) / st["scale"]
            z_glob = (row["amount"] - global_stats["median"]) / global_stats["scale"]
            m_freq = float(merchant_counts[row["merchant"]])
            feat_rows.append([
                math.log1p(row["amount"]),
                z_cat,
                z_glob,
                float(row["dt"].weekday()),
                float(row["dt"].hour),
                math.log1p(m_freq),
            ])
        X = np.asarray(feat_rows, dtype=np.float64)
        iso = IsolationForest(contamination=0.08, random_state=42, n_estimators=100)
        preds = iso.fit_predict(X)
        scores = -iso.decision_function(X)  # higher = more anomalous
        for i, row in enumerate(parsed_rows):
            iso_flags[row["idx"]] = (bool(preds[i] == -1), float(scores[i]))

    alerts: List[Dict[str, Any]] = []
    seen_tx_alerts = set()

    # 1. Transaction-level anomalies: unusually high spend + unusual merchant activity
    for row in parsed_rows:
        st = cat_stats[row["category"]]
        z_cat = (row["amount"] - st["median"]) / st["scale"]
        is_iso, iso_score = iso_flags.get(row["idx"], (False, 0.0))

        if row["amount"] > st["upper_normal"] and (z_cat >= 2.5 or is_iso):
            severity = "HIGH" if z_cat >= 4.0 else "MEDIUM"
            alerts.append({
                "transaction_id": row["id"],
                "category": row["category"],
                "merchant_name": row["merchant"],
                "anomaly_type": "UNUSUALLY_HIGH_TRANSACTION",
                "severity": severity,
                "expected_min": round(st["lower_normal"], 2),
                "expected_max": round(st["upper_normal"], 2),
                "actual_amount": round(row["amount"], 2),
                "anomaly_score": round(max(z_cat, iso_score * 3.0), 3),
                "reason": (
                    f"Transaction '{row['description']}' ({row['amount']:.2f}) is {z_cat:.1f}x robust deviations "
                    f"above your typical {row['category']} median ({st['median']:.2f})."
                ),
                "suggested_action": "Verify this expense was intentional and check if it is a one-off purchase or misentered amount.",
                "classification_note": NON_FRAUD_NOTE,
            })
            seen_tx_alerts.add(row["id"])
        elif (
            merchant_counts[row["merchant"]] == 1
            and len(parsed_rows) >= 8
            and row["amount"] > max(global_stats["median"] * 2.2, global_stats["upper_normal"] * 0.9)
            and is_iso
        ):
            alerts.append({
                "transaction_id": row["id"],
                "category": row["category"],
                "merchant_name": row["merchant"],
                "anomaly_type": "UNUSUAL_MERCHANT_ACTIVITY",
                "severity": "MEDIUM",
                "expected_min": round(global_stats["lower_normal"], 2),
                "expected_max": round(global_stats["upper_normal"], 2),
                "actual_amount": round(row["amount"], 2),
                "anomaly_score": round(max(1.5, iso_score * 3.0), 3),
                "reason": (
                    f"First-time merchant '{row['merchant']}' with amount {row['amount']:.2f} "
                    f"exceeds your normal transaction baseline (median {global_stats['median']:.2f})."
                ),
                "suggested_action": "Confirm you recognize this new merchant and confirm its category.",
                "classification_note": NON_FRAUD_NOTE,
            })
            seen_tx_alerts.add(row["id"])

    # 2. Repeated / duplicate transactions within 48 hours for same merchant and near-identical amount
    for merch, entries in merchant_txs.items():
        if len(entries) < 2:
            continue
        entries_sorted = sorted(entries, key=lambda item: item[0])
        for i in range(1, len(entries_sorted)):
            prev_dt, prev_amt, prev_id = entries_sorted[i - 1]
            cur_dt, cur_amt, cur_id = entries_sorted[i]
            hours_diff = (cur_dt - prev_dt).total_seconds() / 3600.0
            if 0.0 <= hours_diff <= 48.0 and prev_amt > 0 and abs(cur_amt - prev_amt) / prev_amt <= 0.02:
                alerts.append({
                    "transaction_id": cur_id,
                    "category": "Duplicate Check",
                    "merchant_name": merch,
                    "anomaly_type": "REPEATED_TRANSACTION",
                    "severity": "MEDIUM",
                    "expected_min": round(prev_amt, 2),
                    "expected_max": round(prev_amt, 2),
                    "actual_amount": round(cur_amt, 2),
                    "anomaly_score": 2.5,
                    "reason": (
                        f"Repeated transaction to '{merch}' for ~{cur_amt:.2f} within {hours_diff:.1f} hours "
                        f"(previous ID #{prev_id})."
                    ),
                    "suggested_action": "Review whether this was an accidental double entry or duplicate charge.",
                    "classification_note": NON_FRAUD_NOTE,
                })

    # 3. Unexpected recurring payment amount increases (>= 20% jump vs historical merchant median)
    for merch, entries in merchant_txs.items():
        if len(entries) < 3:
            continue
        entries_sorted = sorted(entries, key=lambda item: item[0])
        hist_amts = [e[1] for e in entries_sorted[:-1]]
        latest_dt, latest_amt, latest_id = entries_sorted[-1]
        base_med = float(np.median(hist_amts))
        if base_med > 0 and latest_amt >= base_med * 1.25 and (latest_amt - base_med) >= 2.0:
            pct = ((latest_amt - base_med) / base_med) * 100.0
            alerts.append({
                "transaction_id": latest_id,
                "category": "Recurring Commitments",
                "merchant_name": merch,
                "anomaly_type": "UNEXPECTED_RECURRING_INCREASE",
                "severity": "MEDIUM" if pct < 50 else "HIGH",
                "expected_min": round(base_med * 0.9, 2),
                "expected_max": round(base_med * 1.1, 2),
                "actual_amount": round(latest_amt, 2),
                "anomaly_score": round(pct / 25.0, 3),
                "reason": f"Payment to '{merch}' rose by {pct:.1f}% compared to your historical median ({base_med:.2f}).",
                "suggested_action": "Check whether your subscription tier or utility tariff changed.",
                "classification_note": NON_FRAUD_NOTE,
            })

    # 4. Unexpected monthly category spending spikes (current/latest month vs prior monthly baseline)
    all_months = sorted({row["ym"] for row in parsed_rows})
    if len(all_months) >= 3:
        latest_month = all_months[-1]
        prior_months = all_months[:-1]
        for cat, m_map in cat_monthly.items():
            latest_val = m_map.get(latest_month, 0.0)
            prior_vals = [m_map.get(m, 0.0) for m in prior_months if m_map.get(m, 0.0) > 0]
            if len(prior_vals) >= 2 and latest_val > 0:
                cat_m_stats = _robust_stats(prior_vals)
                if latest_val > cat_m_stats["upper_normal"] and latest_val >= cat_m_stats["median"] * 1.5:
                    pct_inc = ((latest_val - cat_m_stats["median"]) / max(1e-6, cat_m_stats["median"])) * 100.0
                    alerts.append({
                        "transaction_id": None,
                        "category": cat,
                        "merchant_name": None,
                        "anomaly_type": "CATEGORY_SPENDING_SPIKE",
                        "severity": "HIGH" if pct_inc >= 100.0 else "MEDIUM",
                        "expected_min": round(cat_m_stats["lower_normal"], 2),
                        "expected_max": round(cat_m_stats["upper_normal"], 2),
                        "actual_amount": round(latest_val, 2),
                        "anomaly_score": round(pct_inc / 40.0, 3),
                        "reason": (
                            f"{cat} spending in {latest_month} ({latest_val:.2f}) is {pct_inc:.0f}% higher "
                            f"than your typical monthly baseline ({cat_m_stats['median']:.2f})."
                        ),
                        "suggested_action": f"Inspect recent {cat} transactions in {latest_month} and adjust remaining monthly budget.",
                        "classification_note": NON_FRAUD_NOTE,
                    })

    severity_rank = {"HIGH": 3, "MEDIUM": 2, "LOW": 1}
    alerts.sort(key=lambda a: (severity_rank.get(a["severity"], 0), a["anomaly_score"]), reverse=True)

    return {
        "alerts": alerts,
        "transactions_analyzed": len(parsed_rows),
        "data_sufficiency": "SUFFICIENT" if len(parsed_rows) >= 10 else "LIMITED_HISTORY",
        "methodology_note": (
            "Combines per-user Isolation Forest and category-level robust Median/MAD baselines. "
            "Flags unusual statistical behaviour only — never claims confirmed fraud."
        ),
    }


def evaluate_anomaly_detectors() -> Dict[str, Any]:
    """
    Evaluate IsolationForest, RobustZScore, and HybridDetector on a deterministic labelled
    synthetic benchmark (explicitly labeled SYNTHETIC_BENCHMARK).
    """
    rng = np.random.default_rng(42)
    normal_amounts = rng.normal(loc=28.0, scale=7.0, size=90)
    normal_amounts = np.clip(normal_amounts, 5.0, 60.0)
    anomaly_amounts = np.array([145.0, 190.0, 240.0, 175.0, 310.0, 160.0, 215.0, 280.0, 155.0, 205.0])

    amounts = np.concatenate([normal_amounts, anomaly_amounts])
    y_true = np.concatenate([np.zeros(len(normal_amounts), dtype=int), np.ones(len(anomaly_amounts), dtype=int)])

    med = float(np.median(amounts))
    mad = float(np.median(np.abs(amounts - med)))
    scale = max(1.4826 * mad, 1.0)
    z_scores = (amounts - med) / scale

    X = np.column_stack([np.log1p(amounts), z_scores])
    iso = IsolationForest(contamination=0.10, random_state=42, n_estimators=100)
    iso_pred = (iso.fit_predict(X) == -1).astype(int)
    z_pred = (z_scores > 2.5).astype(int)
    hybrid_pred = ((iso_pred == 1) & (z_scores > 2.0)).astype(int)

    def _metrics(y_t: np.ndarray, y_p: np.ndarray, name: str) -> Dict[str, Any]:
        prec = float(precision_score(y_t, y_p, zero_division=0))
        rec = float(recall_score(y_t, y_p, zero_division=0))
        f1 = float(f1_score(y_t, y_p, zero_division=0))
        fp = int(np.sum((y_t == 0) & (y_p == 1)))
        tn = int(np.sum((y_t == 0) & (y_p == 0)))
        fpr = float(fp / max(1, fp + tn))
        return {
            "model_name": name,
            "precision": round(prec, 4),
            "recall": round(rec, 4),
            "f1_score": round(f1, 4),
            "false_positive_rate": round(fpr, 4),
        }

    models = [
        _metrics(y_true, iso_pred, "IsolationForest"),
        _metrics(y_true, z_pred, "RobustZScore"),
        _metrics(y_true, hybrid_pred, "HybridIsolationForestAndMAD"),
    ]
    models.sort(key=lambda m: (m["f1_score"], -m["false_positive_rate"]), reverse=True)

    return {
        "task_type": "ANOMALY_DETECTION",
        "dataset_type": "SYNTHETIC_BENCHMARK",
        "total_samples": len(y_true),
        "anomaly_count": int(np.sum(y_true)),
        "best_model": models[0]["model_name"],
        "models": models,
    }
