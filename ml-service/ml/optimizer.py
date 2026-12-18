"""
Module 9: Mathematically Verified Counterfactual Savings Optimizer.

Uses constrained linear programming (scipy.optimize.linprog) to compute the
minimum-discomfort feasible category spending adjustments required to reach a
savings target without recommending impossible cuts to essential spending.
"""

from __future__ import annotations

import math
from typing import Any, Dict, List, Optional

import numpy as np
from scipy.optimize import linprog

# Maximum realistic monthly reduction ratio per category (never cuts 100% of essentials)
CATEGORY_MAX_REDUCTION_CAP: Dict[str, float] = {
    "Entertainment": 0.65,
    "Shopping & Tech": 0.55,
    "Food & Dining": 0.40,
    "Subscriptions": 0.60,
    "Transportation": 0.30,
    "Utilities & Bills": 0.12,
    "Healthcare": 0.05,
    "Insurance": 0.00,
    "Investments": 0.25,
    "Uncategorized": 0.50,
}

# Discomfort penalty weight per unit reduced (lower = easier to trim first)
CATEGORY_DISCOMFORT_WEIGHT: Dict[str, float] = {
    "Entertainment": 1.0,
    "Shopping & Tech": 1.15,
    "Subscriptions": 1.20,
    "Uncategorized": 1.25,
    "Food & Dining": 1.45,
    "Transportation": 1.80,
    "Investments": 2.20,
    "Utilities & Bills": 3.50,
    "Healthcare": 6.00,
    "Insurance": 10.00,
}


def solve_counterfactual_plan(
    category_monthly_spend: Dict[str, float],
    monthly_income: float,
    recurring_commitments: float,
    remaining_goal_amount: float,
    target_months: int,
    current_monthly_savings: Optional[float] = None,
) -> Dict[str, Any]:
    """
    Solve constrained optimization:
      Minimize sum_i w_i * cut_i
      Subject to:
        0 <= cut_i <= cap_i * spend_i
        sum_i cut_i >= required_monthly_gap
    where required_monthly_gap = max(0, (remaining_goal_amount / target_months) - current_monthly_savings).
    """
    safe_months = max(1, int(target_months))
    remaining = max(0.0, float(remaining_goal_amount))
    total_spend = sum(max(0.0, float(v)) for v in category_monthly_spend.values()) + max(0.0, float(recurring_commitments))

    if current_monthly_savings is None:
        current_savings = float(monthly_income) - total_spend
    else:
        current_savings = float(current_monthly_savings)

    required_monthly_savings = remaining / safe_months
    baseline_feasible_months = (
        math.ceil(remaining / current_savings) if current_savings > 1e-6 else None
    )

    if remaining <= 1e-6:
        return {
            "status": "ALREADY_ACHIEVED",
            "feasible": True,
            "required_monthly_savings": 0.0,
            "current_monthly_savings": round(current_savings, 2),
            "monthly_gap": 0.0,
            "target_months": safe_months,
            "recommended_cuts": [],
            "total_monthly_reduction": 0.0,
            "simulated_monthly_savings": round(current_savings, 2),
            "baseline_completion_months": 0,
            "counterfactual_completion_months": 0,
            "months_saved": 0,
            "counterfactual_summary": "Goal target is already met.",
            "alternative_options": [],
        }

    monthly_gap = max(0.0, required_monthly_savings - current_savings)
    if monthly_gap <= 1e-6:
        return {
            "status": "ON_TRACK",
            "feasible": True,
            "required_monthly_savings": round(required_monthly_savings, 2),
            "current_monthly_savings": round(current_savings, 2),
            "monthly_gap": 0.0,
            "target_months": safe_months,
            "recommended_cuts": [],
            "total_monthly_reduction": 0.0,
            "simulated_monthly_savings": round(current_savings, 2),
            "baseline_completion_months": baseline_feasible_months,
            "counterfactual_completion_months": baseline_feasible_months,
            "months_saved": 0,
            "counterfactual_summary": (
                f"Your current monthly surplus ({current_savings:.2f}/mo) already covers the required "
                f"{required_monthly_savings:.2f}/mo to reach the goal in {safe_months} month(s)."
            ),
            "alternative_options": [],
        }

    # Build bounded decision variables for each non-zero adjustable category
    adjustable: List[Dict[str, Any]] = []
    for cat, raw_amt in category_monthly_spend.items():
        amt = max(0.0, float(raw_amt or 0.0))
        cap_ratio = CATEGORY_MAX_REDUCTION_CAP.get(cat, 0.30)
        max_cut = amt * cap_ratio
        if max_cut >= 0.5:
            adjustable.append({
                "category": cat,
                "current_spend": amt,
                "max_cut": max_cut,
                "cap_pct": round(cap_ratio * 100.0, 1),
                "weight": CATEGORY_DISCOMFORT_WEIGHT.get(cat, 2.0),
            })

    total_max_cut = sum(a["max_cut"] for a in adjustable)
    if not adjustable or total_max_cut < 0.5:
        # Impossible via expense cuts alone (e.g. zero spend logged or essentials only)
        needed_months = (
            math.ceil(remaining / current_savings) if current_savings > 1e-6 else None
        )
        return {
            "status": "INFEASIBLE_WITHOUT_INCOME_OR_TIMELINE_CHANGE",
            "feasible": False,
            "required_monthly_savings": round(required_monthly_savings, 2),
            "current_monthly_savings": round(current_savings, 2),
            "monthly_gap": round(monthly_gap, 2),
            "target_months": safe_months,
            "recommended_cuts": [],
            "total_monthly_reduction": 0.0,
            "simulated_monthly_savings": round(current_savings, 2),
            "baseline_completion_months": baseline_feasible_months,
            "counterfactual_completion_months": needed_months,
            "months_saved": 0,
            "counterfactual_summary": (
                f"Reaching this goal in {safe_months} month(s) requires {required_monthly_savings:.2f}/mo, "
                f"which exceeds realistic category spending cuts alone."
            ),
            "alternative_options": _build_alternatives(
                remaining, current_savings, 0.0, safe_months, required_monthly_savings
            ),
        }

    # If exact target is feasible within category caps, solve LP; otherwise find max feasible cut
    target_cut = min(monthly_gap, total_max_cut)
    c = np.asarray([a["weight"] for a in adjustable], dtype=np.float64)
    A_ub = np.asarray([[-1.0 for _ in adjustable]], dtype=np.float64)
    b_ub = np.asarray([-target_cut], dtype=np.float64)
    bounds = [(0.0, a["max_cut"]) for a in adjustable]

    res = linprog(c, A_ub=A_ub, b_ub=b_ub, bounds=bounds, method="highs")
    if res.success:
        cuts_raw = res.x
    else:
        # Deterministic greedy fallback sorted by lowest discomfort weight
        cuts_raw = np.zeros(len(adjustable), dtype=np.float64)
        rem_gap = target_cut
        for idx in sorted(range(len(adjustable)), key=lambda i: adjustable[i]["weight"]):
            take = min(adjustable[idx]["max_cut"], rem_gap)
            cuts_raw[idx] = take
            rem_gap -= take

    recommended_cuts: List[Dict[str, Any]] = []
    total_reduction = 0.0
    for idx, cut_val in enumerate(cuts_raw):
        if cut_val >= 0.5:
            a = adjustable[idx]
            cut_rounded = round(float(cut_val), 2)
            total_reduction += cut_rounded
            pct = (cut_rounded / max(1e-6, a["current_spend"])) * 100.0
            recommended_cuts.append({
                "category": a["category"],
                "current_monthly_spend": round(a["current_spend"], 2),
                "suggested_monthly_cut": cut_rounded,
                "new_monthly_spend": round(max(0.0, a["current_spend"] - cut_rounded), 2),
                "reduction_pct": round(pct, 1),
                "max_allowed_pct": a["cap_pct"],
            })

    simulated_savings = current_savings + total_reduction
    feasible_in_target = (total_max_cut + 1e-6 >= monthly_gap) and (simulated_savings + 1e-6 >= required_monthly_savings)
    cf_months = math.ceil(remaining / simulated_savings) if simulated_savings > 1e-6 else None
    months_saved = (
        max(0, baseline_feasible_months - cf_months)
        if (baseline_feasible_months is not None and cf_months is not None)
        else 0
    )

    if recommended_cuts:
        parts = [f"reduce {c['category']} by {c['suggested_monthly_cut']:.2f}/mo" for c in recommended_cuts[:3]]
        joined = ", ".join(parts[:-1]) + (" and " + parts[-1] if len(parts) > 1 else parts[0])
        if feasible_in_target:
            summary = (
                f"If you {joined}, your monthly savings increase to {simulated_savings:.2f}/mo "
                f"and you can reach your target in {cf_months} month(s)."
            )
        else:
            summary = (
                f"Even with maximum realistic cuts ({joined}, totaling {total_reduction:.2f}/mo), "
                f"your monthly savings reach {simulated_savings:.2f}/mo (short of {required_monthly_savings:.2f}/mo). "
                f"Consider extending the target timeline or increasing income."
            )
    else:
        summary = "No feasible category adjustments identified."

    return {
        "status": "FEASIBLE" if feasible_in_target else "PARTIALLY_FEASIBLE_EXTEND_TIMELINE",
        "feasible": bool(feasible_in_target),
        "required_monthly_savings": round(required_monthly_savings, 2),
        "current_monthly_savings": round(current_savings, 2),
        "monthly_gap": round(monthly_gap, 2),
        "target_months": safe_months,
        "recommended_cuts": recommended_cuts,
        "total_monthly_reduction": round(total_reduction, 2),
        "simulated_monthly_savings": round(simulated_savings, 2),
        "baseline_completion_months": baseline_feasible_months,
        "counterfactual_completion_months": cf_months,
        "months_saved": months_saved,
        "counterfactual_summary": summary,
        "alternative_options": _build_alternatives(
            remaining, current_savings, total_reduction, safe_months, required_monthly_savings
        ),
    }


def _build_alternatives(
    remaining: float,
    current_savings: float,
    max_cut: float,
    target_months: int,
    required_monthly: float,
) -> List[Dict[str, Any]]:
    alts: List[Dict[str, Any]] = []
    # Option A: Keep current surplus, extend timeline
    if current_savings > 1e-6:
        ext_months = math.ceil(remaining / current_savings)
        if ext_months > target_months:
            alts.append({
                "strategy": "EXTEND_TIMELINE",
                "description": f"Keep current spending unchanged and extend timeline to {ext_months} month(s).",
                "months_required": ext_months,
                "extra_income_needed": 0.0,
            })
    # Option B: Combine realistic cuts + extended timeline
    comb_savings = current_savings + max_cut
    if max_cut > 0 and comb_savings > 1e-6:
        comb_months = math.ceil(remaining / comb_savings)
        alts.append({
            "strategy": "HYBRID_CUT_AND_EXTEND",
            "description": f"Apply {max_cut:.2f}/mo realistic cuts and complete in {comb_months} month(s).",
            "months_required": comb_months,
            "extra_income_needed": 0.0,
        })
    # Option C: Extra monthly income needed alongside max realistic cuts
    income_gap = max(0.0, required_monthly - (current_savings + max_cut))
    if income_gap > 0.5:
        alts.append({
            "strategy": "SUPPLEMENT_INCOME",
            "description": f"Pair realistic cuts with +{income_gap:.2f}/mo additional income to meet the {target_months}-month deadline.",
            "months_required": target_months,
            "extra_income_needed": round(income_gap, 2),
        })
    return alts
