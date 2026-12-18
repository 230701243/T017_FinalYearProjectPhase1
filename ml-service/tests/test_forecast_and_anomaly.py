import unittest
from datetime import datetime, timedelta

from fastapi.testclient import TestClient

from app import app
from ml.anomaly_detector import NON_FRAUD_NOTE, detect_anomalies, evaluate_anomaly_detectors
from ml.forecaster import evaluate_forecasting_models, forecast_expenses


class TestForecastAndAnomaly(unittest.TestCase):
    def setUp(self) -> None:
        self.client = TestClient(app)

    def test_chronological_forecast_with_6_months_history(self) -> None:
        txs = []
        base_months = ["2026-06", "2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12"]
        for i, m in enumerate(base_months):
            txs.append({"amount": 100.0 + i * 20.0, "category": "Food & Dining", "created_at": f"{m}-10T12:00:00"})
            txs.append({"amount": 50.0, "category": "Transportation", "created_at": f"{m}-15T12:00:00"})

        res = forecast_expenses(txs, monthly_income=500.0, recurring_commitments=40.0)
        self.assertEqual(res["next_month"], "2027-01")
        self.assertEqual(res["data_sufficiency"], "SUFFICIENT_USER_HISTORY")
        self.assertGreater(res["predicted_total_expense"], 40.0)
        self.assertEqual(len(res["confidence_interval_90"]), 2)
        self.assertLessEqual(res["confidence_interval_90"][0], res["confidence_interval_90"][1])
        self.assertTrue(len(res["model_comparison"]) == 4)
        self.assertEqual(res["increasing_trends"][0]["category"], "Food & Dining")

    def test_evaluate_forecasting_synthetic_benchmark(self) -> None:
        res = evaluate_forecasting_models([])
        self.assertEqual(res["dataset_type"], "SYNTHETIC_BENCHMARK")
        names = {m["model_name"] for m in res["models"]}
        self.assertEqual(names, {"HistoricalAverage", "LinearRegression", "RandomForest", "GradientBoosting"})

    def test_anomaly_detection_personalized_and_non_fraud_disclaimer(self) -> None:
        now = datetime(2026, 12, 15, 14, 0, 0)
        txs = []
        for i in range(12):
            txs.append({
                "id": i + 1,
                "amount": 15.0 + (i % 3),
                "description": "Swiggy lunch",
                "merchant_name": "swiggy",
                "category": "Food & Dining",
                "created_at": (now - timedelta(days=30 - i * 2)).isoformat(),
            })
        # High outlier
        txs.append({
            "id": 99,
            "amount": 250.0,
            "description": "Luxury feast",
            "merchant_name": "new_venue",
            "category": "Food & Dining",
            "created_at": (now - timedelta(days=1)).isoformat(),
        })
        # Repeated transaction within 1 hour
        txs.append({
            "id": 100,
            "amount": 16.0,
            "description": "Swiggy lunch",
            "merchant_name": "swiggy",
            "category": "Food & Dining",
            "created_at": now.isoformat(),
        })
        txs.append({
            "id": 101,
            "amount": 16.0,
            "description": "Swiggy lunch",
            "merchant_name": "swiggy",
            "category": "Food & Dining",
            "created_at": (now + timedelta(minutes=20)).isoformat(),
        })

        res = detect_anomalies(txs)
        types = {a["anomaly_type"] for a in res["alerts"]}
        self.assertIn("UNUSUALLY_HIGH_TRANSACTION", types)
        self.assertIn("REPEATED_TRANSACTION", types)
        for alert in res["alerts"]:
            self.assertEqual(alert["classification_note"], NON_FRAUD_NOTE)

    def test_anomaly_benchmark_and_endpoints(self) -> None:
        bench = evaluate_anomaly_detectors()
        self.assertEqual(bench["dataset_type"], "SYNTHETIC_BENCHMARK")
        self.assertEqual(len(bench["models"]), 3)

        r = self.client.post("/api/ml/anomalies/evaluate")
        self.assertEqual(r.status_code, 200)
        self.assertEqual(r.json()["task_type"], "ANOMALY_DETECTION")


if __name__ == "__main__":
    unittest.main()
