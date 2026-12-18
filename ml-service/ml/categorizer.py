"""
Module 1: Personalized Multi-Model AI Expense Categorization & Benchmark Engine.

Evaluates Naive Bayes, Logistic Regression, Support Vector Machine (LinearSVC),
and Random Forest using text (merchant + description) and contextual transaction
features (amount, date/time signals, previous category, user category history).
"""

from __future__ import annotations

import hashlib
import json
import math
import os
import re
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import joblib
import numpy as np
from sklearn.base import BaseEstimator, TransformerMixin
from sklearn.calibration import CalibratedClassifierCV
from sklearn.ensemble import RandomForestClassifier
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    accuracy_score,
    confusion_matrix,
    f1_score,
    precision_score,
    recall_score,
)
from sklearn.model_selection import StratifiedKFold, train_test_split
from sklearn.naive_bayes import MultinomialNB
from sklearn.pipeline import FeatureUnion, Pipeline
from sklearn.preprocessing import MinMaxScaler
from sklearn.svm import LinearSVC

EXPENSE_CATEGORIES = [
    "Food & Dining",
    "Utilities & Bills",
    "Shopping & Tech",
    "Transportation",
    "Entertainment",
    "Subscriptions",
    "Healthcare",
    "Insurance",
    "Investments",
]

INCOME_CATEGORIES = [
    "Income & Salary",
    "Freelance & Business",
    "Investments",
]

CONFIDENCE_THRESHOLD = 0.65

ARTIFACTS_DIR = Path(__file__).resolve().parent.parent / "artifacts"
ARTIFACTS_DIR.mkdir(parents=True, exist_ok=True)


def preprocess_text(text: str) -> str:
    """Normalize text while preserving Unicode letters/digits and collapsing numbers."""
    if not text:
        return ""
    cleaned = text.lower().strip()
    cleaned = re.sub(r"\b\d+(?:[.,]\d+)?\b", " <num> ", cleaned)
    cleaned = re.sub(r"[^\w\s<>]", " ", cleaned, flags=re.UNICODE)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned


def extract_merchant_name(description: str, explicit_merchant: Optional[str] = None) -> str:
    """Extract a clean normalized merchant key from explicit merchant or transaction description."""
    if explicit_merchant and explicit_merchant.strip():
        return re.sub(r"\s+", " ", explicit_merchant.strip().lower())

    if not description or not description.strip():
        return "unknown"

    text = description.strip().lower()
    # Strip common payment prefixes / order IDs / dates
    text = re.sub(r"\b(upi|imps|neft|rtgs|pos|card|tx|txn|ref|order|ord|id|paid to|payment to)\b[:\-#]*", " ", text)
    text = re.sub(r"[#\-_/]*\d+[a-z0-9\-]*", " ", text)
    text = re.sub(r"[^\w\s]", " ", text, flags=re.UNICODE)
    tokens = [t for t in text.split() if len(t) >= 2]
    if not tokens:
        return "unknown"
    return " ".join(tokens[:2])


def _parse_date_features(date_str: Optional[str]) -> Tuple[int, int, int]:
    """Return (day_of_week [0..6], day_of_month [1..31], is_weekend [0|1])."""
    if not date_str:
        now = datetime.utcnow()
        dow = now.weekday()
        return dow, now.day, 1 if dow >= 5 else 0
    try:
        iso = date_str.replace("Z", "+00:00")
        dt = datetime.fromisoformat(iso)
        dow = dt.weekday()
        return dow, dt.day, 1 if dow >= 5 else 0
    except Exception:
        return 2, 15, 0


class TransactionTextSelector(BaseEstimator, TransformerMixin):
    """Build combined merchant + description text field for TF-IDF."""

    def fit(self, X: List[Dict[str, Any]], y: Any = None) -> "TransactionTextSelector":
        return self

    def transform(self, X: List[Dict[str, Any]]) -> List[str]:
        out: List[str] = []
        for row in X:
            desc = preprocess_text(str(row.get("description") or ""))
            merch = preprocess_text(str(row.get("merchant_name") or ""))
            prev_cat = preprocess_text(str(row.get("previous_category") or ""))
            # Weight merchant slightly higher by repeating once
            combined = f"{merch} {merch} {desc} prev_{prev_cat}".strip()
            out.append(combined if combined else "empty")
        return out


class TransactionNumericFeatures(BaseEstimator, TransformerMixin):
    """Extract non-negative numeric + user-history features so MultinomialNB works cleanly too."""

    def __init__(self, categories: List[str]):
        self.categories = list(categories)
        self.scaler = MinMaxScaler()

    def _raw_matrix(self, X: List[Dict[str, Any]]) -> np.ndarray:
        rows: List[List[float]] = []
        for row in X:
            amt = max(0.0, float(row.get("amount") or 0.0))
            log_amt = math.log1p(amt)
            dow, dom, is_weekend = _parse_date_features(row.get("transaction_date"))
            prev_cat = str(row.get("previous_category") or "")
            hist: Dict[str, float] = row.get("user_category_history") or {}

            vec = [
                log_amt,
                dow / 6.0,
                dom / 31.0,
                float(is_weekend),
            ]
            # Previous category indicators + user category history priors
            for cat in self.categories:
                vec.append(1.0 if prev_cat.lower() == cat.lower() else 0.0)
            for cat in self.categories:
                vec.append(float(hist.get(cat, 0.0)))
            rows.append(vec)
        return np.asarray(rows, dtype=np.float64)

    def fit(self, X: List[Dict[str, Any]], y: Any = None) -> "TransactionNumericFeatures":
        mat = self._raw_matrix(X)
        if len(mat) > 0:
            self.scaler.fit(mat)
        return self

    def transform(self, X: List[Dict[str, Any]]) -> np.ndarray:
        mat = self._raw_matrix(X)
        if len(mat) == 0:
            return mat
        scaled = self.scaler.transform(mat)
        return np.clip(scaled, 0.0, 1.0)


def _build_feature_union(categories: List[str]) -> FeatureUnion:
    return FeatureUnion(
        transformer_list=[
            (
                "word_tfidf",
                Pipeline([
                    ("selector", TransactionTextSelector()),
                    ("tfidf", TfidfVectorizer(ngram_range=(1, 2), min_df=1, max_features=1500, sublinear_tf=True)),
                ]),
            ),
            (
                "char_tfidf",
                Pipeline([
                    ("selector", TransactionTextSelector()),
                    ("tfidf", TfidfVectorizer(analyzer="char_wb", ngram_range=(3, 5), min_df=1, max_features=1500)),
                ]),
            ),
            ("numeric", TransactionNumericFeatures(categories=categories)),
        ]
    )


def _build_models(categories: List[str], min_class_count: int) -> Dict[str, Pipeline]:
    svm_base = LinearSVC(class_weight="balanced", random_state=42, max_iter=3000)
    if min_class_count >= 3:
        svm_clf: Any = CalibratedClassifierCV(svm_base, cv=3, method="sigmoid")
    elif min_class_count >= 2:
        svm_clf = CalibratedClassifierCV(svm_base, cv=2, method="sigmoid")
    else:
        svm_clf = svm_base

    return {
        "NaiveBayes": Pipeline([
            ("features", _build_feature_union(categories)),
            ("clf", MultinomialNB(alpha=0.5)),
        ]),
        "LogisticRegression": Pipeline([
            ("features", _build_feature_union(categories)),
            ("clf", LogisticRegression(max_iter=1500, class_weight="balanced", C=2.0, random_state=42)),
        ]),
        "SVM": Pipeline([
            ("features", _build_feature_union(categories)),
            ("clf", svm_clf),
        ]),
        "RandomForest": Pipeline([
            ("features", _build_feature_union(categories)),
            ("clf", RandomForestClassifier(n_estimators=120, class_weight="balanced", random_state=42, n_jobs=1)),
        ]),
    }


def _predict_probabilities(pipeline: Pipeline, records: List[Dict[str, Any]]) -> Tuple[np.ndarray, List[str]]:
    clf = pipeline.named_steps["clf"]
    classes = list(clf.classes_)
    if hasattr(pipeline, "predict_proba"):
        probs = pipeline.predict_proba(records)
        return probs, classes
    # Fallback for uncalibrated LinearSVC via softmax over decision_function
    scores = pipeline.decision_function(records)
    if scores.ndim == 1:
        scores = np.column_stack([-scores, scores])
    exp_s = np.exp(scores - np.max(scores, axis=1, keepdims=True))
    probs = exp_s / np.sum(exp_s, axis=1, keepdims=True)
    return probs, classes


def get_synthetic_seed_corpus(transaction_type: str = "EXPENSE") -> List[Dict[str, Any]]:
    """
    Deterministic labeled baseline corpus used strictly for:
    (a) cold-start augmentation when a user lacks training history across categories, and
    (b) reproducible synthetic benchmark experiments (explicitly labeled SYNTHETIC_BENCHMARK).
    """
    if transaction_type.upper() == "INCOME":
        seeds = [
            ("monthly salary credit acme corp", "acme corp", 2500.0, "Income & Salary"),
            ("payroll direct deposit", "payroll", 2800.0, "Income & Salary"),
            ("annual performance bonus", "employer", 800.0, "Income & Salary"),
            ("tax refund direct credit", "irs", 320.0, "Income & Salary"),
            ("cashback reward credit", "bank", 15.0, "Income & Salary"),
            ("stipend internship payout", "university", 400.0, "Income & Salary"),
            ("freelance web app milestone", "upwork", 650.0, "Freelance & Business"),
            ("consulting invoice payment", "client consulting", 950.0, "Freelance & Business"),
            ("fiverr logo design order", "fiverr", 120.0, "Freelance & Business"),
            ("contractor retainer fee", "acme client", 1100.0, "Freelance & Business"),
            ("ui ux contract payout", "design studio", 700.0, "Freelance & Business"),
            ("affiliate commission payout", "partner", 180.0, "Freelance & Business"),
            ("stock dividend quarterly payout", "zerodha", 95.0, "Investments"),
            ("fixed deposit interest credit", "hdfc bank", 140.0, "Investments"),
            ("mutual fund redemption gain", "groww", 310.0, "Investments"),
            ("savings account interest", "icici bank", 45.0, "Investments"),
            ("etf dividend distribution", "vanguard", 110.0, "Investments"),
            ("bond coupon interest payout", "treasury", 160.0, "Investments"),
        ]
    else:
        seeds = [
            ("swiggy dinner order biryani", "swiggy", 12.5, "Food & Dining"),
            ("zomato lunch bowl delivery", "zomato", 9.8, "Food & Dining"),
            ("bigbasket monthly groceries vegetables", "bigbasket", 45.0, "Food & Dining"),
            ("starbucks iced latte coffee", "starbucks", 6.2, "Food & Dining"),
            ("local supermarket milk bread fruits", "supermarket", 22.0, "Food & Dining"),
            ("blinkit quick grocery snacks", "blinkit", 8.4, "Food & Dining"),
            ("bescom electricity power bill", "bescom", 38.0, "Utilities & Bills"),
            ("airtel fiber broadband wifi bill", "airtel", 18.0, "Utilities & Bills"),
            ("monthly apartment house rent", "landlord", 420.0, "Utilities & Bills"),
            ("jio prepaid mobile recharge", "jio", 9.0, "Utilities & Bills"),
            ("piped cooking gas water utility", "gas utility", 16.5, "Utilities & Bills"),
            ("home loan monthly emi", "hdfc loan", 310.0, "Utilities & Bills"),
            ("amazon wireless mechanical keyboard", "amazon", 65.0, "Shopping & Tech"),
            ("flipkart usb c hub electronics", "flipkart", 28.0, "Shopping & Tech"),
            ("myntra casual jacket apparel", "myntra", 42.0, "Shopping & Tech"),
            ("croma headphones gadget store", "croma", 55.0, "Shopping & Tech"),
            ("decathlon running shoes sportswear", "decathlon", 48.0, "Shopping & Tech"),
            ("apple store lightning cable", "apple", 25.0, "Shopping & Tech"),
            ("uber cab office commute", "uber", 7.5, "Transportation"),
            ("ola auto ride railway station", "ola", 4.2, "Transportation"),
            ("shell petrol fuel refill", "shell", 35.0, "Transportation"),
            ("metro transit smart card topup", "metro", 12.0, "Transportation"),
            ("irctc train ticket booking", "irctc", 24.0, "Transportation"),
            ("indigo domestic flight ticket", "indigo", 95.0, "Transportation"),
            ("pvr cinema movie tickets popcorn", "pvr", 14.0, "Entertainment"),
            ("bookmyshow weekend concert show", "bookmyshow", 29.0, "Entertainment"),
            ("steam pc game purchase", "steam", 19.0, "Entertainment"),
            ("bowling alley weekend outing friends", "bowling", 21.0, "Entertainment"),
            ("inox imax movie evening", "inox", 13.0, "Entertainment"),
            ("playstation store game addon", "playstation", 24.0, "Entertainment"),
            ("netflix monthly streaming plan", "netflix", 15.0, "Subscriptions"),
            ("spotify family music subscription", "spotify", 8.0, "Subscriptions"),
            ("golds gym monthly fitness membership", "golds gym", 30.0, "Subscriptions"),
            ("chatgpt plus monthly ai plan", "openai", 20.0, "Subscriptions"),
            ("icloud storage monthly subscription", "apple icloud", 3.0, "Subscriptions"),
            ("youtube premium ad free membership", "youtube", 7.0, "Subscriptions"),
            ("apollo pharmacy prescription medicine", "apollo", 18.5, "Healthcare"),
            ("dental clinic checkup consultation", "dental clinic", 45.0, "Healthcare"),
            ("1mg diagnostic blood lab test", "1mg", 32.0, "Healthcare"),
            ("hospital opd doctor visit fee", "city hospital", 40.0, "Healthcare"),
            ("pharmeasy vitamins chemist order", "pharmeasy", 14.0, "Healthcare"),
            ("eye clinic optician checkup", "eye care", 28.0, "Healthcare"),
            ("lic term life insurance premium", "lic", 110.0, "Insurance"),
            ("star health mediclaim policy renewal", "star health", 145.0, "Insurance"),
            ("hdfc ergo car motor insurance", "hdfc ergo", 125.0, "Insurance"),
            ("icici lombard bike insurance policy", "icici lombard", 52.0, "Insurance"),
            ("max bupa health cover premium", "max bupa", 130.0, "Insurance"),
            ("family health policy annual premium", "health policy", 160.0, "Insurance"),
            ("zerodha equity mutual fund sip", "zerodha", 150.0, "Investments"),
            ("groww index fund monthly sip", "groww", 120.0, "Investments"),
            ("fixed deposit recurring savings", "bank fd", 200.0, "Investments"),
            ("upstox stock equity purchase", "upstox", 175.0, "Investments"),
            ("ppf retirement savings deposit", "ppf", 140.0, "Investments"),
            ("monthly rd recurring deposit", "bank rd", 100.0, "Investments"),
        ]

    out: List[Dict[str, Any]] = []
    for idx, (desc, merch, amt, cat) in enumerate(seeds):
        out.append({
            "description": desc,
            "merchant_name": merch,
            "amount": amt,
            "transaction_date": f"2026-11-{(idx % 27) + 1:02d}T12:00:00",
            "previous_category": "",
            "user_category_history": {},
            "category": cat,
        })
    return out


def _compute_dataset_hash(records: List[Dict[str, Any]], transaction_type: str) -> str:
    payload = json.dumps(
        {
            "tx_type": transaction_type,
            "rows": [
                (
                    r.get("description", ""),
                    r.get("merchant_name", ""),
                    round(float(r.get("amount") or 0.0), 4),
                    r.get("category", ""),
                )
                for r in records
            ],
        },
        sort_keys=True,
    )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()[:16]


def _extract_linear_explanation(
    pipeline: Pipeline, record: Dict[str, Any], predicted_category: str, top_k: int = 5
) -> List[Dict[str, Any]]:
    """Extract top positive/negative feature tokens driving the prediction."""
    try:
        features = pipeline.named_steps["features"]
        clf = pipeline.named_steps["clf"]
        if not hasattr(clf, "coef_"):
            # RandomForest or calibrated classifier: fallback to top non-zero TF-IDF tokens
            word_vec = features.transformer_list[0][1]
            tokens = word_vec.named_steps["selector"].transform([record])[0].split()
            unique = list(dict.fromkeys([t for t in tokens if not t.startswith("prev_")]))[:top_k]
            return [{"feature": tok, "contribution": round(1.0 / max(1, len(unique)), 4)} for tok in unique]

        vec = features.transform([record])
        feature_names: List[str] = []
        for name, trans in features.transformer_list:
            if name in ("word_tfidf", "char_tfidf"):
                tfidf = trans.named_steps["tfidf"]
                feature_names.extend([f"{name}:{f}" for f in tfidf.get_feature_names_out()])
            else:
                feature_names.extend([f"num:{i}" for i in range(vec.shape[1] - len(feature_names))])

        classes = list(clf.classes_)
        if predicted_category not in classes:
            return []
        cls_idx = classes.index(predicted_category)
        coefs = clf.coef_[0] if clf.coef_.shape[0] == 1 else clf.coef_[cls_idx]

        arr = vec.toarray()[0] if hasattr(vec, "toarray") else np.asarray(vec)[0]
        contrib = arr * coefs
        nz = np.where(arr != 0)[0]
        ranked = sorted(nz, key=lambda idx: abs(contrib[idx]), reverse=True)[:top_k]
        return [
            {
                "feature": feature_names[idx].replace("word_tfidf:", "").replace("char_tfidf:", "char:"),
                "contribution": round(float(contrib[idx]), 4),
            }
            for idx in ranked
            if abs(contrib[idx]) > 1e-6
        ]
    except Exception:
        return []


def train_and_predict(
    username: str,
    transaction_type: str,
    candidate: Dict[str, Any],
    user_training_examples: List[Dict[str, Any]],
    preferred_model: str = "LogisticRegression",
) -> Dict[str, Any]:
    """
    Train/load a personalized classifier for `(username, transaction_type)` and classify `candidate`.
    Never mixes EXPENSE and INCOME categories.
    """
    tx_type = transaction_type.upper() if transaction_type else "EXPENSE"
    allowed_categories = INCOME_CATEGORIES if tx_type == "INCOME" else EXPENSE_CATEGORIES

    valid_user_rows = [
        r for r in user_training_examples
        if r.get("category") in allowed_categories and str(r.get("description") or "").strip()
    ]

    # Weight user's own historical corrections strongly (3x) and add cold-start coverage
    # when user has fewer than 15 examples or missing categories.
    user_cats = {r["category"] for r in valid_user_rows}
    if len(valid_user_rows) >= 15 and len(user_cats) >= 3:
        training_rows = list(valid_user_rows)
        training_source = "USER_HISTORY"
    else:
        seeds = get_synthetic_seed_corpus(tx_type)
        # Repeat user corrections 3x so user-specific habits dominate overlapping patterns
        training_rows = list(seeds) + (list(valid_user_rows) * 3)
        training_source = "HYBRID_USER_AND_SEED" if valid_user_rows else "COLD_START_SEED"

    data_hash = _compute_dataset_hash(training_rows, tx_type)
    safe_user = re.sub(r"[^a-zA-Z0-9_\-]", "_", username or "anonymous")
    artifact_path = ARTIFACTS_DIR / f"cat_{safe_user}_{tx_type}_{preferred_model}_{data_hash}.joblib"

    pipeline: Optional[Pipeline] = None
    if artifact_path.exists():
        try:
            pipeline = joblib.load(artifact_path)
        except Exception:
            pipeline = None

    if pipeline is None:
        counts: Dict[str, int] = {}
        for r in training_rows:
            counts[r["category"]] = counts.get(r["category"], 0) + 1
        min_count = min(counts.values()) if counts else 1
        models = _build_models(allowed_categories, min_count)
        model_key = preferred_model if preferred_model in models else "LogisticRegression"
        pipeline = models[model_key]
        y_train = [r["category"] for r in training_rows]
        pipeline.fit(training_rows, y_train)
        try:
            joblib.dump(pipeline, artifact_path)
        except Exception:
            pass

    # Compute user category history proportions if not provided
    cand = dict(candidate)
    if not cand.get("user_category_history") and valid_user_rows:
        total_u = len(valid_user_rows)
        hist: Dict[str, float] = {}
        for r in valid_user_rows:
            c = r["category"]
            hist[c] = hist.get(c, 0.0) + (1.0 / total_u)
        cand["user_category_history"] = hist

    if not cand.get("merchant_name"):
        cand["merchant_name"] = extract_merchant_name(str(cand.get("description") or ""))

    probs, classes = _predict_probabilities(pipeline, [cand])
    prob_row = probs[0]
    sorted_indices = np.argsort(prob_row)[::-1]

    best_idx = int(sorted_indices[0])
    predicted_category = classes[best_idx]
    confidence = float(prob_row[best_idx])

    alternatives = [
        {"category": classes[int(i)], "confidence": round(float(prob_row[int(i)]), 4)}
        for i in sorted_indices[:3]
    ]

    needs_confirmation = confidence < CONFIDENCE_THRESHOLD
    contributions = _extract_linear_explanation(pipeline, cand, predicted_category)

    return {
        "predicted_category": predicted_category,
        "confidence": round(confidence, 4),
        "needs_confirmation": bool(needs_confirmation),
        "confidence_threshold": CONFIDENCE_THRESHOLD,
        "model_used": preferred_model,
        "training_source": training_source,
        "user_examples_count": len(valid_user_rows),
        "merchant_name": cand["merchant_name"],
        "top_alternatives": alternatives,
        "feature_contributions": contributions,
    }


def evaluate_models(
    transaction_type: str = "EXPENSE",
    user_training_examples: Optional[List[Dict[str, Any]]] = None,
) -> Dict[str, Any]:
    """
    Compare Naive Bayes, Logistic Regression, SVM, and Random Forest using real metrics:
    Accuracy, Macro Precision, Macro Recall, Macro F1-score, and Confusion Matrix.

    Never fabricates results: if user_training_examples has < 20 labeled samples or < 2
    classes with >= 3 samples, runs on the labeled synthetic benchmark and tags
    dataset_type = 'SYNTHETIC_BENCHMARK'.
    """
    tx_type = transaction_type.upper() if transaction_type else "EXPENSE"
    allowed_categories = INCOME_CATEGORIES if tx_type == "INCOME" else EXPENSE_CATEGORIES

    valid_user_rows = [
        r for r in (user_training_examples or [])
        if r.get("category") in allowed_categories and str(r.get("description") or "").strip()
    ]

    # Check if user history alone is sufficient for stratified evaluation
    class_counts: Dict[str, int] = {}
    for r in valid_user_rows:
        c = r["category"]
        class_counts[c] = class_counts.get(c, 0) + 1

    eligible_classes = [c for c, cnt in class_counts.items() if cnt >= 3]
    if len(valid_user_rows) >= 20 and len(eligible_classes) >= 2:
        dataset = [r for r in valid_user_rows if r["category"] in eligible_classes]
        dataset_type = "USER_HISTORY"
    else:
        dataset = get_synthetic_seed_corpus(tx_type)
        dataset_type = "SYNTHETIC_BENCHMARK"

    y_all = [r["category"] for r in dataset]
    labels = sorted(list(set(y_all)))
    counts_per_class = {lbl: y_all.count(lbl) for lbl in labels}
    min_class_count = min(counts_per_class.values())

    # Use stratified train/test split (at least 1 test item per class)
    n_classes = len(labels)
    test_size = max(n_classes, int(round(len(dataset) * 0.30)))
    if len(dataset) - test_size < n_classes:
        test_size = n_classes

    X_train, X_test, y_train, y_test = train_test_split(
        dataset, y_all, test_size=test_size, random_state=42, stratify=y_all
    )

    train_min = min(y_train.count(lbl) for lbl in labels)
    models = _build_models(allowed_categories, train_min)

    results: List[Dict[str, Any]] = []
    best_model_name = None
    best_f1 = -1.0

    for name, pipe in models.items():
        pipe.fit(X_train, y_train)
        y_pred = pipe.predict(X_test)

        acc = float(accuracy_score(y_test, y_pred))
        prec = float(precision_score(y_test, y_pred, labels=labels, average="macro", zero_division=0))
        rec = float(recall_score(y_test, y_pred, labels=labels, average="macro", zero_division=0))
        f1 = float(f1_score(y_test, y_pred, labels=labels, average="macro", zero_division=0))
        cm = confusion_matrix(y_test, y_pred, labels=labels).tolist()

        if f1 > best_f1:
            best_f1 = f1
            best_model_name = name

        results.append({
            "model_name": name,
            "accuracy": round(acc, 4),
            "precision_macro": round(prec, 4),
            "recall_macro": round(rec, 4),
            "macro_f1": round(f1, 4),
            "confusion_matrix": cm,
        })

    results.sort(key=lambda r: (r["macro_f1"], r["accuracy"]), reverse=True)

    return {
        "task_type": "CATEGORIZATION",
        "transaction_type": tx_type,
        "dataset_type": dataset_type,
        "total_samples": len(dataset),
        "train_samples": len(X_train),
        "test_samples": len(X_test),
        "labels": labels,
        "best_model": best_model_name,
        "models": results,
    }
