"""
Module 12: Adaptive Financial Behaviour Learning & Concept Drift Monitoring.

Evaluates K-Means clustering (with Silhouette Score) on normalized behavioural
ratios and monitors temporal distribution shift (Jensen-Shannon Divergence / PSI)
only when sufficient multi-month history exists.
"""

from __future__ import annotations

import math
from collections import defaultdict
from datetime import datetime
from typing import Any, Dict, List, Optional, Tuple

import numpy as np
from scipy.spatial.distance import jensenshannon
from sklearn.cluster import KMeans
from sklearn.metrics import silhouette_score
from sklearn.preprocessing import StandardScaler

ESSENTIAL_CATEGORIES = {"Utilities & Bills", "Healthcare", "Insurance", "Food & Dining", "Transportation"}
DISCRETIONARY_CATEGORIES = {"Shopping & Tech", "Entertainment", "Subscriptions"}


def _month_key(raw: Optional[str]) -> Optional[str]:
    if not raw:
        return None
    try:
        return datetime.fromisoformat(raw.replace("Z", "+00:00")).strftime("%Y-%m")
    except Exception:
        return raw[:7] if len(raw) >= 7 and raw[4] == "-" else None


def _get_synthetic_cohort_profiles() -> List[Dict[str, Any]]:
    """
    Reference synthetic behavioral cohort used strictly to fit K-Means cluster geometry
    when evaluating a single user (since a single user is 1 point and cannot form clusters alone),
    and for reproducible synthetic clustering benchmarks.
    """
    rng = np.random.default_rng(42)
    archetypes = [
        # (savings_rate, discretionary_share, essential_share, volatility_cv, recurring_ratio)
        ("Consistent Saver Pattern", (0.35, 0.15, 0.45, 0.15, 0.15)),
        ("High Discretionary Spend Pattern", (0.08, 0.50, 0.38, 0.35, 0.25)),
        ("Essential-Expense-Heavy Pattern", (0.10, 0.12, 0.72, 0.18, 0.35)),
        ("Irregular / Variable Spend Pattern", (0.15, 0.32, 0.45, 0.72, 0.18)),
        ("Goal-Oriented Saver Pattern", (0.28, 0.20, 0.48, 0.20, 0.12)),
    ]
    rows: List[Dict[str, Any]] = []
    for label, centers in archetypes:
        for _ in range(18):
            vec = [
                float(np.clip(rng.normal(centers[0], 0.05), -0.2, 0.7)),
                float(np.clip(rng.normal(centers[1], 0.05), 0.02, 0.8)),
                float(np.clip(rng.normal(centers[2], 0.06), 0.10, 0.9)),
                float(np.clip(rng.normal(centers[3], 0.06), 0.03, 1.2)),
                float(np.clip(rng.normal(centers[4], 0.05), 0.02, 0.7)),
            ]
            rows.append({"pattern_label": label, "features": vec})
    return rows


def _describe_behaviour_pattern(vec: List[float], has_active_goals: bool) -> Dict[str, str]:
    savings_rate, disc_share, ess_share, vol_cv, rec_ratio = vec
    if vol_cv >= 0.48:
        return {
            "pattern": "Irregular / Variable Spend Pattern",
            "analytical_description": "Analytical observation: month-to-month expenditure shows elevated variance compared with steady baselines.",
        }
    if savings_rate >= 0.25 and has_active_goals:
        return {
            "pattern": "Goal-Oriented Saver Pattern",
            "analytical_description": "Analytical observation: healthy positive savings surplus paired with active goal tracking.",
        }
    if savings_rate >= 0.25:
        return {
            "pattern": "Consistent Saver Pattern",
            "analytical_description": "Analytical observation: sustained positive monthly savings rate with controlled discretionary spending.",
        }
    if disc_share >= 0.35:
        return {
            "pattern": "High Discretionary Spend Pattern",
            "analytical_description": "Analytical observation: a relatively large share of total outflow goes to discretionary categories (shopping, dining out, entertainment).",
        }
    return {
        "pattern": "Essential-Expense-Heavy Pattern",
        "analytical_description": "Analytical observation: most monthly outflow is absorbed by essential bills, utilities, healthcare, or recurring commitments.",
    }


def analyze_user_behaviour(
    transactions: List[Dict[str, Any]],
    monthly_income: float = 0.0,
    recurring_commitments: float = 0.0,
    has_active_goals: bool = False,
) -> Dict[str, Any]:
    if not transactions:
        return {
            "data_sufficiency": "NO_DATA",
            "analytical_pattern": "Insufficient Data",
            "analytical_description": "Add transactions to build an adaptive financial behaviour profile.",
            "behaviour_metrics": {},
            "drift_monitoring": {
                "status": "INSUFFICIENT_HISTORY_FOR_DRIFT",
                "drift_detected": False,
                "note": "Requires at least 4 active months of transaction history to monitor concept drift.",
            },
        }

    monthly_totals: Dict[str, float] = defaultdict(float)
    cat_totals: Dict[str, float] = defaultdict(float)
    cat_monthly: Dict[str, Dict[str, float]] = defaultdict(lambda: defaultdict(float))
    total_spend = 0.0

    for tx in transactions:
        amt = max(0.0, float(tx.get("amount") or 0.0))
        cat = str(tx.get("category") or "Uncategorized")
        mk = _month_key(tx.get("created_at") or tx.get("transaction_date")) or "unknown"
        total_spend += amt
        cat_totals[cat] += amt
        if mk != "unknown":
            monthly_totals[mk] += amt
            cat_monthly[mk][cat] += amt

    n_months = max(1, len(monthly_totals))
    avg_monthly_spend = (total_spend / n_months) + max(0.0, float(recurring_commitments))
    eff_income = max(0.0, float(monthly_income))
    savings_rate = (eff_income - avg_monthly_spend) / eff_income if eff_income > 0 else 0.0

    ess_amt = sum(v for c, v in cat_totals.items() if c in ESSENTIAL_CATEGORIES)
    disc_amt = sum(v for c, v in cat_totals.items() if c in DISCRETIONARY_CATEGORIES)
    ess_share = ess_amt / max(1e-6, total_spend)
    disc_share = disc_amt / max(1e-6, total_spend)

    m_vals = list(monthly_totals.values())
    if len(m_vals) >= 2 and np.mean(m_vals) > 1e-6:
        vol_cv = float(np.std(m_vals) / np.mean(m_vals))
    else:
        vol_cv = 0.15

    rec_ratio = (recurring_commitments / eff_income) if eff_income > 0 else 0.0
    user_vec = [savings_rate, disc_share, ess_share, vol_cv, rec_ratio]

    # Fit K-Means on reference behavioral cohort + user vector to assign cluster & silhouette score
    cohort = _get_synthetic_cohort_profiles()
    X_cohort = np.asarray([r["features"] for r in cohort], dtype=np.float64)
    scaler = StandardScaler().fit(X_cohort)
    X_scaled = scaler.transform(X_cohort)
    kmeans = KMeans(n_clusters=5, random_state=42, n_init=10).fit(X_scaled)
    sil = float(silhouette_score(X_scaled, kmeans.labels_))
    user_cluster = int(kmeans.predict(scaler.transform([user_vec]))[0])

    pattern_info = _describe_behaviour_pattern(user_vec, has_active_goals)

    # Category preferences (top 3 categories by share)
    top_cats = sorted(
        [{"category": k, "share_pct": round((v / max(1e-6, total_spend)) * 100.0, 1)} for k, v in cat_totals.items()],
        key=lambda x: x["share_pct"],
        reverse=True,
    )[:4]

    # Concept Drift Monitoring (only when >= 4 months exist)
    sorted_months = sorted(monthly_totals.keys())
    if len(sorted_months) >= 4:
        split = len(sorted_months) // 2
        early_months = sorted_months[:split]
        recent_months = sorted_months[split:]

        all_cats = sorted(cat_totals.keys())
        early_dist = np.asarray([sum(cat_monthly[m].get(c, 0.0) for m in early_months) + 1e-3 for c in all_cats], dtype=np.float64)
        recent_dist = np.asarray([sum(cat_monthly[m].get(c, 0.0) for m in recent_months) + 1e-3 for c in all_cats], dtype=np.float64)
        early_dist /= np.sum(early_dist)
        recent_dist /= np.sum(recent_dist)

        jsd = float(jensenshannon(early_dist, recent_dist) ** 2)
        early_mean = float(np.mean([monthly_totals[m] for m in early_months]))
        recent_mean = float(np.mean([monthly_totals[m] for m in recent_months]))
        spend_shift_pct = ((recent_mean - early_mean) / max(1e-6, early_mean)) * 100.0
        drift_detected = jsd > 0.12 or abs(spend_shift_pct) > 30.0

        drift_info = {
            "status": "DRIFT_DETECTED" if drift_detected else "STABLE_DISTRIBUTION",
            "drift_detected": bool(drift_detected),
            "jensen_shannon_divergence": round(jsd, 4),
            "spend_shift_pct": round(spend_shift_pct, 2),
            "early_window_months": early_months,
            "recent_window_months": recent_months,
            "recommendation": (
                "Spending behaviour shifted significantly; re-run categorization and forecasting model evaluations."
                if drift_detected
                else "Spending distribution remains consistent across historical windows."
            ),
        }
    else:
        drift_info = {
            "status": "INSUFFICIENT_HISTORY_FOR_DRIFT",
            "drift_detected": False,
            "months_observed": len(sorted_months),
            "note": f"Observed {len(sorted_months)} active month(s); concept-drift monitoring activates once >= 4 months of history exist.",
        }

    return {
        "data_sufficiency": "SUFFICIENT" if len(sorted_months) >= 3 else "LIMITED_HISTORY",
        "analytical_pattern": pattern_info["pattern"],
        "analytical_description": pattern_info["analytical_description"],
        "kmeans_cluster_id": user_cluster,
        "cohort_silhouette_score": round(sil, 4),
        "top_category_preferences": top_cats,
        "behaviour_metrics": {
            "savings_rate_pct": round(savings_rate * 100.0, 2),
            "essential_spend_pct": round(ess_share * 100.0, 2),
            "discretionary_spend_pct": round(disc_share * 100.0, 2),
            "spending_volatility_cv": round(vol_cv, 3),
            "recurring_commitments_pct": round(rec_ratio * 100.0, 2),
            "months_observed": len(sorted_months),
        },
        "drift_monitoring": drift_info,
    }


def evaluate_clustering_models() -> Dict[str, Any]:
    """
    Evaluate K-Means clustering across k = 2..6 on the synthetic behavioural cohort
    using Silhouette Score and inertia (explicitly labeled SYNTHETIC_BENCHMARK).
    """
    cohort = _get_synthetic_cohort_profiles()
    X = np.asarray([r["features"] for r in cohort], dtype=np.float64)
    X_scaled = StandardScaler().fit_transform(X)

    results: List[Dict[str, Any]] = []
    best_k = 5
    best_sil = -1.0

    for k in range(2, 7):
        km = KMeans(n_clusters=k, random_state=42, n_init=10).fit(X_scaled)
        sil = float(silhouette_score(X_scaled, km.labels_))
        if sil > best_sil:
            best_sil = sil
            best_k = k
        results.append({
            "k": k,
            "silhouette_score": round(sil, 4),
            "inertia": round(float(km.inertia_), 2),
        })

    return {
        "task_type": "BEHAVIOUR_CLUSTERING",
        "dataset_type": "SYNTHETIC_BENCHMARK",
        "total_profiles": len(cohort),
        "best_k": best_k,
        "best_silhouette_score": round(best_sil, 4),
        "k_sweep": results,
    }
