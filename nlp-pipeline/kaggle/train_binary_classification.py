"""
╔══════════════════════════════════════════════════════════════════╗
║  ApexCore — Binary Classification (Price UP or DOWN)            ║
║  ────────────────────────────────────────────────────────────    ║
║  Target: Y = 1 (Price Goes UP), Y = 0 (Price Goes DOWN)          ║
║  Model:  XGBClassifier (binary:logistic)                         ║
║  Data:   aaron7sun/stocknews                                     ║
╚══════════════════════════════════════════════════════════════════╝
"""

import os
import re
import json
import warnings
import datetime as dt

import numpy as np
import pandas as pd
import matplotlib.pyplot as plt
import seaborn as sns
from sklearn.preprocessing import RobustScaler
from sklearn.metrics import (
    accuracy_score,
    roc_auc_score,
    precision_score,
    recall_score,
    f1_score,
    confusion_matrix,
    classification_report,
)
import xgboost as xgb
import joblib

import nltk
nltk.download("vader_lexicon", quiet=True)
from nltk.sentiment.vader import SentimentIntensityAnalyzer

warnings.filterwarnings("ignore")
sns.set_theme(style="darkgrid")

# ── 1. RESOLVE DATASET PATH ─────────────────────────────────────
try:
    import kagglehub
    DATASET_DIR = path  # Uses 'path' from kagglehub download cell
except Exception:
    DATASET_DIR = "/kaggle/input/datasets/aaron7sun/stocknews"

if not os.path.exists(DATASET_DIR):
    DATASET_DIR = "/kaggle/input/stocknews"

STOCK_FILE = os.path.join(DATASET_DIR, "upload_DJIA_table.csv")
NEWS_FILE  = os.path.join(DATASET_DIR, "Combined_News_DJIA.csv")
OUTPUT_DIR = "/kaggle/working"
os.makedirs(OUTPUT_DIR, exist_ok=True)

print(f"📂 Loading data from: {DATASET_DIR}")

# ── 2. LOAD STOCK DATA & COMPUTE STATIONARY INDICATORS ──────────
stock_df = pd.read_csv(STOCK_FILE)
stock_df["Date"] = pd.to_datetime(stock_df["Date"])
stock_df = stock_df.sort_values("Date").reset_index(drop=True)

print(f"✓ Loaded {len(stock_df)} stock price bars")

def engineer_features(df):
    d = df.copy()

    # Returns / Momentum
    d["Return_1d"] = d["Close"].pct_change()
    d["Return_2d"] = d["Close"].pct_change(2)
    d["Return_3d"] = d["Close"].pct_change(3)
    d["Return_5d"] = d["Close"].pct_change(5)

    # Trend distances
    for w in [5, 10, 20, 50]:
        sma = d["Close"].rolling(w).mean()
        ema = d["Close"].ewm(span=w, adjust=False).mean()
        d[f"Dist_SMA_{w}"] = (d["Close"] - sma) / sma
        d[f"Dist_EMA_{w}"] = (d["Close"] - ema) / ema

    # RSI (14) & Momentum
    delta = d["Close"].diff()
    gain = delta.where(delta > 0, 0.0).rolling(14).mean()
    loss = (-delta.where(delta < 0, 0.0)).rolling(14).mean()
    rs = gain / loss.replace(0, np.nan)
    d["RSI"] = 100 - (100 / (1 + rs))
    d["RSI_Slope"] = d["RSI"] - d["RSI"].shift(2)

    # Normalized MACD
    ema12 = d["Close"].ewm(span=12, adjust=False).mean()
    ema26 = d["Close"].ewm(span=26, adjust=False).mean()
    macd = (ema12 - ema26) / d["Close"]
    macd_signal = macd.ewm(span=9, adjust=False).mean()
    d["MACD_Norm"] = macd
    d["MACD_Hist_Norm"] = macd - macd_signal

    # Bollinger Bands %B & Bandwidth
    sma20 = d["Close"].rolling(20).mean()
    std20 = d["Close"].rolling(20).std()
    upper = sma20 + 2 * std20
    lower = sma20 - 2 * std20
    d["BB_PctB"] = (d["Close"] - lower) / (upper - lower)
    d["BB_Width"] = (upper - lower) / sma20

    # Normalized Volatility (ATR / Price)
    hl = d["High"] - d["Low"]
    hc = (d["High"] - d["Close"].shift()).abs()
    lc = (d["Low"] - d["Close"].shift()).abs()
    d["ATR_Norm"] = pd.concat([hl, hc, lc], axis=1).max(axis=1).rolling(14).mean() / d["Close"]

    # Volume Z-Score & Price/Volume interaction
    vol_sma = d["Volume"].rolling(20).mean()
    vol_std = d["Volume"].rolling(20).std().replace(0, np.nan)
    d["Vol_ZScore"] = (d["Volume"] - vol_sma) / vol_std
    d["Price_Vol_Interaction"] = d["Return_1d"] * d["Vol_ZScore"]

    # Intraday Candlestick Range
    d["Intraday_Range"] = (d["High"] - d["Low"]) / d["Close"]

    return d

stock_df = engineer_features(stock_df)

# ── 3. SCORE FINANCIAL NEWS HEADLINES (VADER) ───────────────────
print("🧠 Scoring headlines with financial VADER lexicon...")

news_df = pd.read_csv(NEWS_FILE)
news_df["Date"] = pd.to_datetime(news_df["Date"])

sia = SentimentIntensityAnalyzer()
sia.lexicon.update({
    "bull": 2.8, "bullish": 3.2, "rally": 2.5, "surge": 2.6, "rebound": 2.0,
    "beat": 2.2, "exceed": 2.0, "upgrade": 2.4, "growth": 1.8, "dividend": 1.4,
    "buyback": 2.2, "profit": 1.8, "gain": 1.8, "record": 2.0,
    "bear": -2.8, "bearish": -3.2, "plunge": -3.0, "crash": -3.8, "slump": -2.5,
    "miss": -2.2, "downgrade": -2.5, "recession": -3.0, "fraud": -3.8, "bankrupt": -4.0,
    "investigation": -2.0, "warning": -1.8, "crisis": -3.0, "selloff": -2.8,
})

def clean_text(val):
    if not isinstance(val, str) or not val.strip():
        return ""
    text = re.sub(r"^b[\'\"]", "", val.strip())
    return re.sub(r"[\'\"]$", "", text)

headline_cols = [c for c in news_df.columns if c.startswith("Top")]
daily_sent = []

for _, row in news_df.iterrows():
    scores = []
    weighted_scores = []
    
    for i, col in enumerate(headline_cols):
        text = clean_text(row[col])
        if text:
            comp = sia.polarity_scores(text)["compound"]
            scores.append(comp)
            # Rank weighting: headline 1 has highest impact
            weight = 1.0 / np.sqrt(i + 1)
            weighted_scores.append(comp * weight)

    if scores:
        mean_s = np.mean(scores)
        weighted_mean = np.sum(weighted_scores) / sum(1.0 / np.sqrt(i + 1) for i in range(len(scores)))
        daily_sent.append({
            "Date": row["Date"],
            "Label": row["Label"],  # Ground-truth binary target (1 = UP, 0 = DOWN)
            "sentiment_compound_mean": float(mean_s),
            "sentiment_weighted": float(weighted_mean),
            "sentiment_max_bull": float(np.max(scores)),
            "sentiment_max_bear": float(np.min(scores)),
            "sentiment_dispersion": float(np.max(scores) - np.min(scores)),
            "sentiment_positive_ratio": float(np.mean([s > 0.05 for s in scores])),
        })

sent_df = pd.DataFrame(daily_sent)
sent_df["sentiment_3d_sma"] = sent_df["sentiment_weighted"].rolling(3).mean()
sent_df["sentiment_5d_sma"] = sent_df["sentiment_weighted"].rolling(5).mean()
sent_df["sentiment_surprise"] = sent_df["sentiment_weighted"] - sent_df["sentiment_5d_sma"]

# Merge Stock Data + News Sentiment
merged_df = pd.merge(stock_df, sent_df, on="Date", how="inner")
clean_df = merged_df.dropna().reset_index(drop=True)

print(f"✓ Merged dataset: {len(clean_df)} trading days")

# ── 4. TARGET SELECTION: BINARY DIRECTION (1 = UP, 0 = DOWN) ────
# Label is already 1 if market went UP, 0 if market went DOWN or flat
y = clean_df["Label"].values

exclude = ["Date", "Label", "Open", "High", "Low", "Close", "Volume", "Adj Close"]
feature_cols = [c for c in clean_df.columns if c not in exclude]

print(f"✓ Selected {len(feature_cols)} features for binary classifier")

X = clean_df[feature_cols].values
dates = clean_df["Date"].values

# 80/20 Chronological Split (No lookahead bias)
split_idx = int(len(clean_df) * 0.80)
X_train, X_val = X[:split_idx], X[split_idx:]
y_train, y_val = y[:split_idx], y[split_idx:]
dates_val = dates[split_idx:]

scaler = RobustScaler()
X_train_scaled = scaler.fit_transform(X_train)
X_val_scaled = scaler.transform(X_val)

# ── 5. TRAIN REGULARIZED XGBOOST CLASSIFIER ─────────────────────
print("\n🚀 Training XGBoost Binary Classifier (binary:logistic)...")

clf = xgb.XGBClassifier(
    objective="binary:logistic",
    eval_metric=["logloss", "auc"],
    n_estimators=600,
    learning_rate=0.02,
    max_depth=3,            # Shallow trees prevent memorizing historical noise
    subsample=0.80,
    colsample_bytree=0.80,
    gamma=0.2,
    reg_alpha=0.5,          # L1 Regularization
    reg_lambda=2.0,         # L2 Regularization
    random_state=42,
    n_jobs=-1,
)

clf.fit(
    X_train_scaled, y_train,
    eval_set=[(X_val_scaled, y_val)],
    verbose=100
)

# ── 6. EVALUATE CLASSIFICATION METRICS ──────────────────────────
y_prob = clf.predict_proba(X_val_scaled)[:, 1]  # Probability that price goes UP
y_pred = (y_prob >= 0.50).astype(int)

acc = accuracy_score(y_val, y_pred)
auc = roc_auc_score(y_val, y_prob)
prec = precision_score(y_val, y_pred)
rec = recall_score(y_val, y_pred)
f1 = f1_score(y_val, y_pred)

print("\n" + "═" * 55)
print("  🎯 BINARY CLASSIFICATION VALIDATION RESULTS:")
print("═" * 55)
print(f"  ✅ Directional Accuracy:  {acc * 100:.2f}%")
print(f"  ✅ ROC-AUC Score:         {auc:.4f}")
print(f"  ✅ Precision (Win Rate):  {prec * 100:.2f}%")
print(f"  ✅ Recall (Coverage):     {rec * 100:.2f}%")
print(f"  ✅ F1 Score:              {f1:.4f}")
print("═" * 55)

cm = confusion_matrix(y_val, y_pred)
print("\nConfusion Matrix:")
print(f"  True DOWN: {cm[0][0]:3d} | False UP (Bad Buy): {cm[0][1]:3d}")
print(f"  False DOWN: {cm[1][0]:2d} | True UP (Good Buy):  {cm[1][1]:3d}")

# ── 7. PLOTS ────────────────────────────────────────────────────
plt.figure(figsize=(14, 5))
plt.plot(dates_val, y_prob, label="Model Probability P(Price Goes UP)", color="#6366f1", alpha=0.85)
plt.axhline(0.50, color="#ef4444", linestyle="--", label="Decision Boundary (50%)")
plt.scatter(dates_val[y_val == 1], np.ones(sum(y_val == 1)) * 0.95, color="#10b981", marker="^", s=25, label="Actual UP Days")
plt.scatter(dates_val[y_val == 0], np.ones(sum(y_val == 0)) * 0.05, color="#ef4444", marker="v", s=25, label="Actual DOWN Days")
plt.title(f"ApexCore Binary Forecasting — Accuracy: {acc*100:.1f}%, ROC-AUC: {auc:.3f}", fontsize=13, fontweight="bold")
plt.xlabel("Date")
plt.ylabel("Probability of UP")
plt.legend(loc="lower left")
plt.tight_layout()
plt.savefig(f"{OUTPUT_DIR}/binary_prediction_plot.png", dpi=150)
plt.show()

# Top 15 Feature Importances
plt.figure(figsize=(10, 5))
importances = pd.Series(clf.feature_importances_, index=feature_cols).sort_values(ascending=False).head(15)
importances.plot(kind="barh", color="#6366f1")
plt.title("Top 15 Predictive Drivers of Price Direction", fontsize=12, fontweight="bold")
plt.gca().invert_yaxis()
plt.tight_layout()
plt.savefig(f"{OUTPUT_DIR}/feature_importance.png", dpi=150)
plt.show()

# ── 8. EXPORT ARTIFACTS FOR APEXCORE / FASTAPI ──────────────────
print("\n💾 Exporting production artifacts to /kaggle/working/...")

clf.save_model(f"{OUTPUT_DIR}/apex_xgboost_model.json")
joblib.dump(scaler, f"{OUTPUT_DIR}/apex_scaler.joblib")

config = {
    "feature_names": feature_cols,
    "feature_count": len(feature_cols),
    "task_type": "classification",
    "forecast_horizon": 1,
    "dataset": "aaron7sun/stocknews",
    "target": "Binary Direction (1 = UP, 0 = DOWN)",
    "metrics": {
        "accuracy": round(float(acc), 4),
        "roc_auc": round(float(auc), 4),
        "precision": round(float(prec), 4),
        "recall": round(float(rec), 4),
        "f1_score": round(float(f1), 4),
    },
    "exported_at": dt.datetime.utcnow().isoformat(),
}
with open(f"{OUTPUT_DIR}/apex_feature_config.json", "w") as f:
    json.dump(config, f, indent=2)

print("✅ Finished! Download these 3 files from /kaggle/working/:")
print("   1. apex_xgboost_model.json")
print("   2. apex_scaler.joblib")
print("   3. apex_feature_config.json")
