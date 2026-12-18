import unittest

from fastapi.testclient import TestClient

from app import app
from ml.behaviour_learner import analyze_user_behaviour, evaluate_clustering_models


class TestBehaviourLearner(unittest.TestCase):
    def setUp(self) -> None:
        self.client = TestClient(app)

    def test_behaviour_profile_and_concept_drift_across_4_months(self) -> None:
        txs = [
            # Early 2 months: mostly essential food & utilities
            {"amount": 200.0, "category": "Food & Dining", "created_at": "2026-08-10T10:00:00"},
            {"amount": 300.0, "category": "Utilities & Bills", "created_at": "2026-08-15T10:00:00"},
            {"amount": 210.0, "category": "Food & Dining", "created_at": "2026-09-10T10:00:00"},
            {"amount": 290.0, "category": "Utilities & Bills", "created_at": "2026-09-15T10:00:00"},
            # Recent 2 months: huge shift into Shopping & Tech + Entertainment
            {"amount": 600.0, "category": "Shopping & Tech", "created_at": "2026-10-10T10:00:00"},
            {"amount": 350.0, "category": "Entertainment", "created_at": "2026-10-18T10:00:00"},
            {"amount": 650.0, "category": "Shopping & Tech", "created_at": "2026-11-10T10:00:00"},
            {"amount": 400.0, "category": "Entertainment", "created_at": "2026-11-18T10:00:00"},
        ]
        res = analyze_user_behaviour(txs, monthly_income=1500.0, recurring_commitments=50.0, has_active_goals=True)
        self.assertTrue(res["drift_monitoring"]["drift_detected"])
        self.assertEqual(res["drift_monitoring"]["status"], "DRIFT_DETECTED")
        self.assertIn("Pattern", res["analytical_pattern"])

    def test_short_history_defers_concept_drift(self) -> None:
        txs = [{"amount": 40.0, "category": "Food & Dining", "created_at": "2026-12-05T10:00:00"}]
        res = analyze_user_behaviour(txs, monthly_income=1000.0)
        self.assertEqual(res["drift_monitoring"]["status"], "INSUFFICIENT_HISTORY_FOR_DRIFT")
        self.assertFalse(res["drift_monitoring"]["drift_detected"])

    def test_clustering_benchmark_endpoint(self) -> None:
        bench = evaluate_clustering_models()
        self.assertEqual(bench["dataset_type"], "SYNTHETIC_BENCHMARK")
        self.assertGreater(bench["best_silhouette_score"], 0.2)

        resp = self.client.post("/api/ml/behaviour/evaluate")
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.json()["task_type"], "BEHAVIOUR_CLUSTERING")


if __name__ == "__main__":
    unittest.main()
