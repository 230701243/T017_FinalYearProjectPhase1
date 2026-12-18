import unittest
from datetime import datetime, timedelta

from fastapi.testclient import TestClient

from app import app
from ml.explainer import (
    explain_anomaly_transaction,
    explain_categorization_prediction,
    explain_forecast_drivers,
    run_categorization_ablation_study,
)


class TestShapExplainer(unittest.TestCase):
    def setUp(self) -> None:
        self.client = TestClient(app)

    def test_shap_categorization_explanation(self) -> None:
        res = explain_categorization_prediction(
            description="Swiggy dinner biryani order",
            merchant_name="swiggy",
            amount=14.0,
        )
        self.assertEqual(res["shap_explainer"], "shap.LinearExplainer")
        self.assertEqual(res["predicted_category"], "Food & Dining")
        self.assertTrue(len(res["local_contributions"]) > 0)
        self.assertTrue(len(res["global_importance"]) > 0)

    def test_shap_forecast_explanation_with_7_months(self) -> None:
        txs = [
            {"amount": 100.0 + i * 25.0, "category": "Food & Dining", "created_at": f"2026-0{i + 1}-12T10:00:00"}
            for i in range(7)
        ]
        res = explain_forecast_drivers(txs)
        self.assertEqual(res["status"], "OK")
        self.assertEqual(res["shap_explainer"], "shap.TreeExplainer")
        self.assertEqual(len(res["local_contributions"]), 6)

    def test_shap_anomaly_explanation(self) -> None:
        now = datetime(2026, 12, 15, 12, 0)
        txs = [
            {
                "id": i + 1,
                "amount": 20.0 + i,
                "description": "Swiggy lunch",
                "merchant_name": "swiggy",
                "category": "Food & Dining",
                "created_at": (now - timedelta(days=20 - i)).isoformat(),
            }
            for i in range(11)
        ]
        txs.append({
            "id": 999,
            "amount": 500.0,
            "description": "Luxury watch",
            "merchant_name": "watch_co",
            "category": "Food & Dining",
            "created_at": now.isoformat(),
        })
        res = explain_anomaly_transaction(txs, target_transaction_id=999)
        self.assertEqual(res["status"], "OK")
        self.assertEqual(res["target_transaction_id"], 999)
        self.assertEqual(len(res["local_contributions"]), 6)

    def test_ablation_endpoint(self) -> None:
        res = run_categorization_ablation_study("EXPENSE")
        self.assertEqual(res["dataset_type"], "SYNTHETIC_BENCHMARK")
        self.assertEqual(len(res["results"]), 3)

        resp = self.client.post("/api/ml/explain/categorize", json={"description": "Netflix streaming monthly", "amount": 15.0})
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.json()["predicted_category"], "Subscriptions")


if __name__ == "__main__":
    unittest.main()
