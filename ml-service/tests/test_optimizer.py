import unittest

from fastapi.testclient import TestClient

from app import app
from ml.optimizer import solve_counterfactual_plan


class TestCounterfactualOptimizer(unittest.TestCase):
    def setUp(self) -> None:
        self.client = TestClient(app)

    def test_feasible_cuts_prioritize_discretionary_over_essentials(self) -> None:
        res = solve_counterfactual_plan(
            category_monthly_spend={
                "Entertainment": 120.0,
                "Shopping & Tech": 180.0,
                "Food & Dining": 250.0,
                "Utilities & Bills": 300.0,
                "Insurance": 100.0,
            },
            monthly_income=1100.0,
            recurring_commitments=50.0,
            remaining_goal_amount=1200.0,
            target_months=6,  # needs 200/mo; current surplus = 1100 - 1000 = 100/mo -> gap = 100/mo
        )
        self.assertTrue(res["feasible"])
        self.assertEqual(res["status"], "FEASIBLE")
        self.assertAlmostEqual(res["total_monthly_reduction"], 100.0, delta=1.0)
        cut_cats = {c["category"] for c in res["recommended_cuts"]}
        self.assertNotIn("Insurance", cut_cats)
        self.assertNotIn("Utilities & Bills", cut_cats)

    def test_impossible_target_never_recommends_impossible_plan(self) -> None:
        res = solve_counterfactual_plan(
            category_monthly_spend={"Utilities & Bills": 400.0, "Insurance": 100.0},
            monthly_income=550.0,
            recurring_commitments=50.0,
            remaining_goal_amount=5000.0,
            target_months=2,  # needs 2500/mo; totally infeasible via cuts
        )
        self.assertFalse(res["feasible"])
        self.assertNotEqual(res["status"], "FEASIBLE")
        self.assertTrue(len(res["alternative_options"]) >= 1)

    def test_endpoint_optimize(self) -> None:
        resp = self.client.post(
            "/api/ml/counterfactual/optimize",
            json={
                "category_monthly_spend": {"Shopping & Tech": 200.0, "Entertainment": 100.0},
                "monthly_income": 500.0,
                "recurring_commitments": 50.0,
                "remaining_goal_amount": 1000.0,
                "target_months": 4,
            },
        )
        self.assertEqual(resp.status_code, 200)
        self.assertIn("counterfactual_summary", resp.json())


if __name__ == "__main__":
    unittest.main()
