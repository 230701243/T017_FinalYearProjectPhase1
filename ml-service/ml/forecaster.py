"""
Module 2: Advanced Chronological Expense Forecasting & Model Evaluation Engine.

Evaluates Historical Average Baseline, Linear Regression, Random Forest Regressor,
and Gradient Boosting Regressor with strict chronological train/test splitting
(zero future data leakage).
"""

from __future__ import annotations

import math
from collections import defaultdict
from datetime import datetime
from typing import Any, Dict, List, Optional, Tuple

import numpy as np
from sklearn.ensemble import GradientBoostingRegressor, RandomForestRegressor
from sklearn.linear_model import LinearRegression
from sklearn.metrics import mean_absolute_error, mean_squared_error


def _month_key(date_str: Optional[str]) -> Optional[str]:
    if not date_str:
        return None
    try:
        dt = datetime.fromisoformat(date_str.replace("Z", "+00:00"))
        return dt.strftime("%Y-%m")
    except Exception:
        if len(date_str) >= 7 and date_str[4] == "-":
            return date_str[:7]
        return None


def _next_month_str(ym: str) -> str:
    year, month = map(int, ym.split("-"))
    if month == 12:
        return f"{year + 1:04d}-01"
    return f"{year:04d}-{month + 1:02d}"


def _build_month_sequence(monthly_totals: Dict[str, float]) -> List[str]:
    if not monthly_totals:
        now = datetime.utcnow()
        return [now.strftime("%Y-%m")]
    sorted_keys = sorted(monthly_totals.keys())
    start = sorted_keys[0]
    end = sorted_keys[-1]
    seq = [start]
    cur = start
    while cur < end and len(seq) < 120:
        cur = _next_month_str(cur)
        seq.append(cur)
    return seq


def _build_lag_features(values: List[float], months: List[str]) -> Tuple[np.ndarray, np.ndarray]:
    """
    Build leakage-free autoregressive + calendar features at index t using ONLY t-1, t-2, t-3.
    """
    X: List[List[float]] = []
    y: List[float] = []
    for t in range(len(values)):
        lag1 = values[t - 1] if t >= 1 else values[0]
        lag2 = values[t - 2] if t >= 2 else lag1
        roll3 = float(np.mean(values[max(0, t - 3):t])) if t >= 1 else values[0]
        month_num = int(months[t].split("-")[1])
        sin_m = math.sin(2.0 * math.pi * month_num / 12.0)
        cos_m = math.cos(2.0 * math.pi * month_num / 12.0)
        X.append([float(t), lag1, lag2, roll3, sin_m, cos_m])
        y.append(float(values[t]))
    return np.asarray(X, dtype=np.float64), np.asarray(y, dtype=np.float64)


def _compute_metrics(y_true: np.ndarray, y_pred: np.ndarray) -> Dict[str, Optional[float]]:
    mae = float(mean_absolute_error(y_true, y_pred))
    rmse = float(math.sqrt(mean_squared_error(y_true, y_pred)))
    nonzero_mask = np.abs(y_true) > 1e-6
    if np.any(nonzero_mask):
        mape = float(np.mean(np.abs((y_true[nonzero_mask] - y_pred[nonzero_mask]) / y_true[nonzero_mask])) * 100.0)
    else:
        mape = None
    return {
        "mae": round(mae, 2),
        "rmse": round(rmse, 2),
        "mape": round(mape, 2) if mape is not None else None,
    }


def _model_builders() -> Dict[str, Any]:
    return {
        "HistoricalAverage": None,
        "LinearRegression": lambda: LinearRegression(),
        "RandomForest": lambda: RandomForestRegressor(n_estimators=100, max_depth=4, random_state=42, n_jobs=1),
        "GradientBoosting": lambda: GradientBoostingRegressor(n_estimators=80, max_depth=3, learning_rate=0.08, random_state=42),
    }


def get_synthetic_monthly_series() -> Tuple[List[str], List[float]]:
    """
    Deterministic 24-month synthetic expenditure series with seasonality and gradual trend,
    used solely for benchmark experiments when user history has < 6 months.
    """
    months: List[str] = []
    values: List[float] = []
    ym = "2025-01"
    for idx in range(24):
        months.append(ym)
        seasonal = 60.0 * math.sin(2.0 * math.pi * (idx % 12) / 12.0)
        festival = 110.0 if (idx % 12) in (9, 10) else 0.0
        trend = 8.5 * idx
        noise = ((idx * 37) % 29) - 14.0
        values.append(round(820.0 + trend + seasonal + festival + noise, 2))
        ym = _next_month_str(ym)
    return months, values


def _evaluate_series(months: List[str], values: List[float]) -> Dict[str, Any]:
    """Chronological holdout evaluation (last ~25% of months, minimum 2 test months)."""
    n = len(values)
    test_size = max(2, min(6, int(round(n * 0.25))))
    split_idx = n - test_size

    X_all, y_all = _build_lag_features(values, months)
    # Exclude t=0 from model fitting if split_idx > 3 so lag features are grounded
    start_train = 1 if split_idx > 3 else 0
    X_train, y_train = X_all[start_train:split_idx], y_all[start_train:split_idx]
    X_test, y_test = X_all[split_idx:], y_all[split_idx:]
    test_months = months[split_idx:]

    builders = _model_builders()
    comparison: List[Dict[str, Any]] = []
    best_model = "HistoricalAverage"
    best_mae = float("inf")
    predictions_by_model: Dict[str, List[float]] = {}

    for name, builder in builders.items():
        if name == "HistoricalAverage":
            train_mean = float(np.mean(y_all[:split_idx]))
            preds = np.full(len(y_test), train_mean, dtype=np.float64)
        else:
            model = builder()
            model.fit(X_train, y_train)
            preds = np.clip(model.predict(X_test), 0.0, None)

        metrics = _compute_metrics(y_test, preds)
        predictions_by_model[name] = [round(float(p), 2) for p in preds]
        if metrics["mae"] is not None and metrics["mae"] < best_mae:
            best_mae = metrics["mae"]
            best_model = name

        comparison.append({
            "model_name": name,
            "mae": metrics["mae"],
            "rmse": metrics["rmse"],
            "mape": metrics["mape"],
        })

    comparison.sort(key=lambda r: (r["mae"], r["rmse"]))

    actual_vs_predicted = [
        {
            "month": test_months[i],
            "actual": round(float(y_test[i]), 2),
            "predicted": predictions_by_model[best_model][i],
            "baseline_predicted": predictions_by_model["HistoricalAverage"][i],
        }
        for i in range(len(test_months))
    ]

    return {
        "best_model": best_model,
        "train_months": split_idx,
        "test_months": test_size,
        "models": comparison,
        "actual_vs_predicted": actual_vs_predicted,
    }


def forecast_expenses(
    transactions: List[Dict[str, Any]],
    monthly_income: float = 0.0,
    recurring_commitments: float = 0.0,
) -> Dict[str, Any]:
    """
    Generate advanced next-month total & category-wise expense forecast,
    chronological model comparison, confidence interval, and trend detection.
    """
    monthly_totals: Dict[str, float] = defaultdict(float)
    cat_monthly: Dict[str, Dict[str, float]] = defaultdict(lambda: defaultdict(float))

    for tx in transactions:
        mk = _month_key(tx.get("created_at") or tx.get("transaction_date"))
        if not mk:
            continue
        amt = max(0.0, float(tx.get("amount") or 0.0))
        cat = str(tx.get("category") or "Uncategorized")
        monthly_totals[mk] += amt
        cat_monthly[cat][mk] += amt

    if not monthly_totals:
        now = datetime.utcnow().strftime("%Y-%m")
        return {
            "next_month": _next_month_str(now),
            "data_sufficiency": "INSUFFICIENT_DATA",
            "months_observed": 0,
            "selected_model": "HistoricalAverage",
            "predicted_variable_expense": 0.0,
            "recurring_commitments": round(recurring_commitments, 2),
            "predicted_total_expense": round(recurring_commitments, 2),
            "confidence_interval_90": [round(recurring_commitments, 2), round(recurring_commitments, 2)],
            "expected_income": round(monthly_income, 2),
            "expected_savings": round(monthly_income - recurring_commitments, 2),
            "cash_flow_outlook": "SURPLUS" if monthly_income >= recurring_commitments else "DEFICIT",
            "category_forecasts": [],
            "increasing_trends": [],
            "model_comparison": [],
            "actual_vs_predicted": [],
            "methodology_note": "No historical transactions found; forecast reflects recurring commitments only.",
        }

    months = _build_month_sequence(monthly_totals)
    values = [round(monthly_totals.get(m, 0.0), 2) for m in months]
    next_month = _next_month_str(months[-1])

    # Determine data sufficiency & select forecast strategy honestly
    if len(values) >= 6:
        eval_res = _evaluate_series(months, values)
        selected_model = eval_res["best_model"]
        model_comparison = eval_res["models"]
        actual_vs_predicted = eval_res["actual_vs_predicted"]
        data_sufficiency = "SUFFICIENT_USER_HISTORY"

        X_all, y_all = _build_lag_features(values, months)
        next_idx = len(values)
        lag1 = values[-1]
        lag2 = values[-2] if len(values) >= 2 else lag1
        roll3 = float(np.mean(values[-3:]))
        next_m_num = int(next_month.split("-")[1])
        X_next = np.asarray([[
            float(next_idx),
            lag1,
            lag2,
            roll3,
            math.sin(2.0 * math.pi * next_m_num / 12.0),
            math.cos(2.0 * math.pi * next_m_num / 12.0),
        ]], dtype=np.float64)

        if selected_model == "HistoricalAverage":
            predicted_var = float(np.mean(values))
            residuals = y_all - predicted_var
        else:
            model = _model_builders()[selected_model]()
            model.fit(X_all[1:], y_all[1:])
            predicted_var = float(max(0.0, model.predict(X_next)[0]))
            residuals = y_all[1:] - np.clip(model.predict(X_all[1:]), 0.0, None)
        res_std = float(np.std(residuals)) if len(residuals) > 1 else max(10.0, predicted_var * 0.15)
    elif len(values) >= 3:
        # 3..5 months: compare HistoricalAverage vs LinearRegression chronologically (1 holdout month)
        data_sufficiency = "LIMITED_USER_HISTORY"
        split = len(values) - 1
        train_vals = values[:split]
        test_val = values[split]

        mean_pred = float(np.mean(train_vals))
        x_tr = np.arange(len(train_vals), dtype=np.float64).reshape(-1, 1)
        lr = LinearRegression().fit(x_tr, train_vals)
        lr_holdout = float(max(0.0, lr.predict([[float(split)]])[0]))

        mae_mean = abs(test_val - mean_pred)
        mae_lr = abs(test_val - lr_holdout)
        model_comparison = [
            {"model_name": "HistoricalAverage", "mae": round(mae_mean, 2), "rmse": round(mae_mean, 2), "mape": round(mae_mean / max(1e-6, test_val) * 100.0, 2) if test_val > 0 else None},
            {"model_name": "LinearRegression", "mae": round(mae_lr, 2), "rmse": round(mae_lr, 2), "mape": round(mae_lr / max(1e-6, test_val) * 100.0, 2) if test_val > 0 else None},
        ]
        model_comparison.sort(key=lambda r: r["mae"])
        selected_model = model_comparison[0]["model_name"]

        if selected_model == "LinearRegression":
            lr_full = LinearRegression().fit(np.arange(len(values), dtype=np.float64).reshape(-1, 1), values)
            predicted_var = float(max(0.0, lr_full.predict([[float(len(values))]])[0]))
        else:
            predicted_var = float(np.mean(values))

        actual_vs_predicted = [{
            "month": months[-1],
            "actual": round(test_val, 2),
            "predicted": round(lr_holdout if selected_model == "LinearRegression" else mean_pred, 2),
            "baseline_predicted": round(mean_pred, 2),
        }]
        res_std = float(np.std(values)) if len(values) > 1 else max(10.0, predicted_var * 0.2)
    else:
        data_sufficiency = "COLD_START"
        selected_model = "HistoricalAverage"
        predicted_var = float(np.mean(values))
        model_comparison = []
        actual_vs_predicted = [{"month": months[i], "actual": values[i], "predicted": round(predicted_var, 2), "baseline_predicted": round(predicted_var, 2)} for i in range(len(values))]
        res_std = max(10.0, predicted_var * 0.25)

    # Category-wise linear trend + baseline projection
    category_forecasts: List[Dict[str, Any]] = []
    increasing_trends: List[Dict[str, Any]] = []
    for cat, m_map in cat_monthly.items():
        cat_vals = [m_map.get(m, 0.0) for m in months]
        cat_mean = float(np.mean(cat_vals))
        if len(cat_vals) >= 2:
            x_c = np.arange(len(cat_vals), dtype=np.float64).reshape(-1, 1)
            lr_c = LinearRegression().fit(x_c, cat_vals)
            slope = float(lr_c.coef_[0])
            proj_c = float(max(0.0, lr_c.predict([[float(len(cat_vals))]])[0]))
        else:
            slope = 0.0
            proj_c = cat_mean

        trend = "STABLE"
        if slope > max(2.0, cat_mean * 0.08):
            trend = "INCREASING"
            increasing_trends.append({
                "category": cat,
                "monthly_slope": round(slope, 2),
                "historical_average": round(cat_mean, 2),
                "projected_next_month": round(proj_c, 2),
            })
        elif slope < -max(2.0, cat_mean * 0.08):
            trend = "DECREASING"

        category_forecasts.append({
            "category": cat,
            "projected_amount": round(proj_c, 2),
            "historical_average": round(cat_mean, 2),
            "monthly_slope": round(slope, 2),
            "trend": trend,
        })

    category_forecasts.sort(key=lambda c: c["projected_amount"], reverse=True)
    increasing_trends.sort(key=lambda c: c["monthly_slope"], reverse=True)

    margin_90 = 1.645 * res_std
    lower_bound = max(0.0, predicted_var - margin_90) + recurring_commitments
    upper_bound = predicted_var + margin_90 + recurring_commitments
    total_projected = predicted_var + recurring_commitments
    expected_savings = monthly_income - total_projected

    return {
        "next_month": next_month,
        "data_sufficiency": data_sufficiency,
        "months_observed": len(values),
        "selected_model": selected_model,
        "predicted_variable_expense": round(predicted_var, 2),
        "recurring_commitments": round(recurring_commitments, 2),
        "predicted_total_expense": round(total_projected, 2),
        "confidence_interval_90": [round(lower_bound, 2), round(upper_bound, 2)],
        "expected_income": round(monthly_income, 2),
        "expected_savings": round(expected_savings, 2),
        "cash_flow_outlook": "SURPLUS" if expected_savings >= 0 else "DEFICIT",
        "category_forecasts": category_forecasts,
        "increasing_trends": increasing_trends,
        "model_comparison": model_comparison,
        "actual_vs_predicted": actual_vs_predicted,
        "methodology_note": (
            "Chronological walk-forward split (no future data leakage) comparing HistoricalAverage, "
            "LinearRegression, RandomForest, and GradientBoosting."
            if len(values) >= 6
            else f"Observed {len(values)} month(s); complex tree models deferred until >= 6 months of history exist."
        ),
    }


def evaluate_forecasting_models(transactions: List[Dict[str, Any]]) -> Dict[str, Any]:
    """
    Research benchmark comparing HistoricalAverage, LinearRegression, RandomForest, and GradientBoosting.
    Uses user's own history when >= 8 active months exist; otherwise runs on deterministic synthetic
    benchmark series and marks dataset_type = 'SYNTHETIC_BENCHMARK'.
    """
    monthly_totals: Dict[str, float] = defaultdict(float)
    for tx in transactions:
        mk = _month_key(tx.get("created_at") or tx.get("transaction_date"))
        if mk:
            monthly_totals[mk] += max(0.0, float(tx.get("amount") or 0.0))

    months = _build_month_sequence(monthly_totals) if monthly_totals else []
    if len(months) >= 8:
        values = [round(monthly_totals.get(m, 0.0), 2) for m in months]
        dataset_type = "USER_HISTORY"
    else:
        months, values = get_synthetic_monthly_series()
        dataset_type = "SYNTHETIC_BENCHMARK"

    res = _evaluate_series(months, values)
    return {
        "task_type": "FORECASTING",
        "dataset_type": dataset_type,
        "total_months": len(months),
        **res,
    }
