"""
FastAPI ML Microservice for the AI-Powered Personal Financial Intelligence System.
"""

from __future__ import annotations

from typing import Any, Dict, List, Optional

from fastapi import FastAPI
from pydantic import BaseModel, Field

from ml.categorizer import (
    evaluate_models,
    extract_merchant_name,
    train_and_predict,
)
from ml.forecaster import (
    evaluate_forecasting_models,
    forecast_expenses,
)
from ml.anomaly_detector import (
    detect_anomalies,
    evaluate_anomaly_detectors,
)
from ml.optimizer import solve_counterfactual_plan
from ml.behaviour_learner import analyze_user_behaviour, evaluate_clustering_models
from ml.explainer import (
    explain_anomaly_transaction,
    explain_categorization_prediction,
    explain_forecast_drivers,
    run_categorization_ablation_study,
)

app = FastAPI(
    title="Personal Financial Intelligence ML Service",
    version="1.0.0",
    description="ML categorization, forecasting, anomaly detection, optimization, and SHAP explainability service.",
)


class TrainingRow(BaseModel):
    description: str
    merchant_name: Optional[str] = None
    amount: float = 0.0
    transaction_date: Optional[str] = None
    previous_category: Optional[str] = None
    category: str


class CategorizeRequest(BaseModel):
    username: str = "anonymous"
    transaction_type: str = "EXPENSE"
    description: str
    merchant_name: Optional[str] = None
    amount: float = 0.0
    transaction_date: Optional[str] = None
    previous_category: Optional[str] = None
    user_category_history: Dict[str, float] = Field(default_factory=dict)
    training_examples: List[TrainingRow] = Field(default_factory=list)
    preferred_model: str = "LogisticRegression"


class EvaluateCategorizationRequest(BaseModel):
    transaction_type: str = "EXPENSE"
    training_examples: List[TrainingRow] = Field(default_factory=list)


class TransactionRecord(BaseModel):
    id: Optional[int] = None
    amount: float = 0.0
    description: str = ""
    merchant_name: Optional[str] = None
    category: str = "Uncategorized"
    created_at: Optional[str] = None


class ForecastRequest(BaseModel):
    transactions: List[TransactionRecord] = Field(default_factory=list)
    monthly_income: float = 0.0
    recurring_commitments: float = 0.0


class AnomalyRequest(BaseModel):
    transactions: List[TransactionRecord] = Field(default_factory=list)


class CounterfactualRequest(BaseModel):
    category_monthly_spend: Dict[str, float] = Field(default_factory=dict)
    monthly_income: float = 0.0
    recurring_commitments: float = 0.0
    remaining_goal_amount: float = 0.0
    target_months: int = 6
    current_monthly_savings: Optional[float] = None


class BehaviourRequest(BaseModel):
    transactions: List[TransactionRecord] = Field(default_factory=list)
    monthly_income: float = 0.0
    recurring_commitments: float = 0.0
    has_active_goals: bool = False


class ExplainCategorizeRequest(BaseModel):
    description: str
    merchant_name: Optional[str] = None
    amount: float = 0.0
    transaction_date: Optional[str] = None
    transaction_type: str = "EXPENSE"
    training_examples: List[TrainingRow] = Field(default_factory=list)


class ExplainAnomalyRequest(BaseModel):
    transactions: List[TransactionRecord] = Field(default_factory=list)
    target_transaction_id: Optional[int] = None


@app.get("/health")
def health() -> Dict[str, str]:
    return {"status": "ok", "service": "financial-intelligence-ml"}


@app.post("/api/ml/categorize/predict")
def predict_category(req: CategorizeRequest) -> Dict[str, Any]:
    candidate = {
        "description": req.description,
        "merchant_name": req.merchant_name or extract_merchant_name(req.description),
        "amount": req.amount,
        "transaction_date": req.transaction_date,
        "previous_category": req.previous_category,
        "user_category_history": req.user_category_history,
    }
    examples = [row.model_dump() for row in req.training_examples]
    return train_and_predict(
        username=req.username,
        transaction_type=req.transaction_type,
        candidate=candidate,
        user_training_examples=examples,
        preferred_model=req.preferred_model,
    )


@app.post("/api/ml/categorize/evaluate")
def evaluate_categorization(req: EvaluateCategorizationRequest) -> Dict[str, Any]:
    examples = [row.model_dump() for row in req.training_examples]
    return evaluate_models(
        transaction_type=req.transaction_type,
        user_training_examples=examples,
    )


@app.post("/api/ml/forecast/predict")
def predict_forecast(req: ForecastRequest) -> Dict[str, Any]:
    txs = [t.model_dump() for t in req.transactions]
    return forecast_expenses(
        transactions=txs,
        monthly_income=req.monthly_income,
        recurring_commitments=req.recurring_commitments,
    )


@app.post("/api/ml/forecast/evaluate")
def evaluate_forecast(req: ForecastRequest) -> Dict[str, Any]:
    txs = [t.model_dump() for t in req.transactions]
    return evaluate_forecasting_models(transactions=txs)


@app.post("/api/ml/anomalies/detect")
def detect_user_anomalies(req: AnomalyRequest) -> Dict[str, Any]:
    txs = [t.model_dump() for t in req.transactions]
    return detect_anomalies(transactions=txs)


@app.post("/api/ml/anomalies/evaluate")
def evaluate_anomalies() -> Dict[str, Any]:
    return evaluate_anomaly_detectors()


@app.post("/api/ml/counterfactual/optimize")
def optimize_counterfactual(req: CounterfactualRequest) -> Dict[str, Any]:
    return solve_counterfactual_plan(
        category_monthly_spend=req.category_monthly_spend,
        monthly_income=req.monthly_income,
        recurring_commitments=req.recurring_commitments,
        remaining_goal_amount=req.remaining_goal_amount,
        target_months=req.target_months,
        current_monthly_savings=req.current_monthly_savings,
    )


@app.post("/api/ml/behaviour/analyze")
def analyze_behaviour(req: BehaviourRequest) -> Dict[str, Any]:
    txs = [t.model_dump() for t in req.transactions]
    return analyze_user_behaviour(
        transactions=txs,
        monthly_income=req.monthly_income,
        recurring_commitments=req.recurring_commitments,
        has_active_goals=req.has_active_goals,
    )


@app.post("/api/ml/behaviour/evaluate")
def evaluate_behaviour() -> Dict[str, Any]:
    return evaluate_clustering_models()


@app.post("/api/ml/explain/categorize")
def explain_categorize(req: ExplainCategorizeRequest) -> Dict[str, Any]:
    examples = [row.model_dump() for row in req.training_examples]
    return explain_categorization_prediction(
        description=req.description,
        merchant_name=req.merchant_name,
        amount=req.amount,
        transaction_date=req.transaction_date,
        transaction_type=req.transaction_type,
        user_training_examples=examples,
    )


@app.post("/api/ml/explain/forecast")
def explain_forecast(req: ForecastRequest) -> Dict[str, Any]:
    txs = [t.model_dump() for t in req.transactions]
    return explain_forecast_drivers(transactions=txs)


@app.post("/api/ml/explain/anomaly")
def explain_anomaly(req: ExplainAnomalyRequest) -> Dict[str, Any]:
    txs = [t.model_dump() for t in req.transactions]
    return explain_anomaly_transaction(
        transactions=txs,
        target_transaction_id=req.target_transaction_id,
    )


@app.post("/api/ml/research/ablation")
def run_ablation(transaction_type: str = "EXPENSE") -> Dict[str, Any]:
    return run_categorization_ablation_study(transaction_type=transaction_type)
