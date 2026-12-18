import unittest

from fastapi.testclient import TestClient

from app import app
from ml.categorizer import (
    CONFIDENCE_THRESHOLD,
    EXPENSE_CATEGORIES,
    INCOME_CATEGORIES,
    evaluate_models,
    extract_merchant_name,
    train_and_predict,
)


class TestCategorizer(unittest.TestCase):
    def setUp(self) -> None:
        self.client = TestClient(app)

    def test_health_endpoint(self) -> None:
        resp = self.client.get("/health")
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.json()["status"], "ok")

    def test_merchant_extraction(self) -> None:
        self.assertEqual(extract_merchant_name("UPI-SWIGGY ORDER #48291"), "swiggy")
        self.assertEqual(extract_merchant_name("Paid to Zomato", "Zomato India"), "zomato india")

    def test_predict_expense_never_returns_income_category(self) -> None:
        res = train_and_predict(
            username="test_user",
            transaction_type="EXPENSE",
            candidate={
                "description": "Swiggy biryani dinner delivery",
                "amount": 15.0,
                "transaction_date": "2026-12-10T20:00:00",
            },
            user_training_examples=[],
            preferred_model="LogisticRegression",
        )
        self.assertIn(res["predicted_category"], EXPENSE_CATEGORIES)
        self.assertEqual(res["predicted_category"], "Food & Dining")
        self.assertGreaterEqual(res["confidence"], 0.0)
        self.assertLessEqual(res["confidence"], 1.0)
        self.assertEqual(len(res["top_alternatives"]), 3)

    def test_predict_income_stays_in_income_categories(self) -> None:
        res = train_and_predict(
            username="test_user",
            transaction_type="INCOME",
            candidate={
                "description": "Monthly consulting invoice client payout",
                "amount": 1200.0,
            },
            user_training_examples=[],
        )
        self.assertIn(res["predicted_category"], INCOME_CATEGORIES)
        self.assertEqual(res["predicted_category"], "Freelance & Business")

    def test_ambiguous_input_flags_needs_confirmation(self) -> None:
        res = train_and_predict(
            username="cold_user",
            transaction_type="EXPENSE",
            candidate={
                "description": "miscellaneous xyzqqq item",
                "amount": 10.0,
            },
            user_training_examples=[],
        )
        self.assertEqual(res["confidence_threshold"], CONFIDENCE_THRESHOLD)
        self.assertTrue(res["needs_confirmation"])

    def test_evaluate_all_four_models_returns_real_metrics_and_confusion_matrix(self) -> None:
        report = evaluate_models(transaction_type="EXPENSE", user_training_examples=[])
        self.assertEqual(report["dataset_type"], "SYNTHETIC_BENCHMARK")
        model_names = {m["model_name"] for m in report["models"]}
        self.assertEqual(model_names, {"NaiveBayes", "LogisticRegression", "SVM", "RandomForest"})
        n_labels = len(report["labels"])
        for m in report["models"]:
            self.assertGreaterEqual(m["accuracy"], 0.0)
            self.assertLessEqual(m["accuracy"], 1.0)
            self.assertGreaterEqual(m["macro_f1"], 0.0)
            self.assertLessEqual(m["macro_f1"], 1.0)
            self.assertEqual(len(m["confusion_matrix"]), n_labels)
            for row in m["confusion_matrix"]:
                self.assertEqual(len(row), n_labels)

    def test_fastapi_predict_and_evaluate_endpoints(self) -> None:
        pred_resp = self.client.post(
            "/api/ml/categorize/predict",
            json={
                "username": "alice",
                "transaction_type": "EXPENSE",
                "description": "Apollo pharmacy medical tablets",
                "amount": 22.5,
            },
        )
        self.assertEqual(pred_resp.status_code, 200)
        self.assertEqual(pred_resp.json()["predicted_category"], "Healthcare")

        eval_resp = self.client.post(
            "/api/ml/categorize/evaluate",
            json={"transaction_type": "EXPENSE", "training_examples": []},
        )
        self.assertEqual(eval_resp.status_code, 200)
        self.assertEqual(len(eval_resp.json()["models"]), 4)


if __name__ == "__main__":
    unittest.main()
