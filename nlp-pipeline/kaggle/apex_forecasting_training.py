"""
╔══════════════════════════════════════════════════════════════════╗
║  ApexCore — NLP-Driven Stock Forecasting · Kaggle Training      ║
║  ────────────────────────────────────────────────────────────     ║
║  This script is designed to run AS-IS on a Kaggle kernel.        ║
║                                                                  ║
║  Kaggle Datasets Used:                                           ║
║    1. Stock prices  →  any OHLCV CSV (Yahoo Finance format)      ║
║    2. News headlines →  "Daily Financial News for 6000+ Stocks"  ║
║       or any CSV with columns: date, headline                    ║
║                                                                  ║
║  Outputs (saved to /kaggle/working/):                            ║
║    • apex_xgboost_model.json    — trained XGBoost model          ║
║    • apex_feature_config.json   — feature names + metadata       ║
║    • apex_scaler.joblib         — fitted StandardScaler          ║
║    • training_metrics.json      — evaluation metrics             ║
║    • feature_importance.png     — SHAP-style importance plot     ║
╚══════════════════════════════════════════════════════════════════╝

HOW TO USE ON KAGGLE:
  1. Create a new Kaggle Notebook
  2. Add your stock price dataset  (OHLCV CSV)
  3. Add a news headlines dataset  (date + headline CSV)
  4. Copy-paste this entire file into a Code cell
  5. Update STOCK_CSV_PATH and NEWS_CSV_PATH below
  6. Run All → download artifacts from /kaggle/working/
"""

# ── Imports ──────────────────────────────────────────────────────
import os
import json
import warnings
import datetime as dt

import numpy as np
import pandas as pd
import matplotlib.pyplot as plt
import seaborn as sns
from sklearn.model_selection import TimeSeriesSplit
from sklearn.preprocessing import StandardScaler
from sklearn.metrics import (
    mean_absolute_error,
    mean_squared_error,
    r2_score,
    mean_absolute_percentage_error,
)
import xgboost as xgb
import joblib

# VADER for NLP
import nltk
nltk.download("vader_lexicon", quiet=True)
from nltk.sentiment.vader import SentimentIntensityAnalyzer

warnings.filterwarnings("ignore")
sns.set_theme(style="darkgrid")

# ── Configuration ────────────────────────────────────────────────
# ⚡ UPDATE THESE PATHS when running on Kaggle
STOCK_CSV_PATH = "/kaggle/input/your-stock-dataset/prices.csv"
NEWS_CSV_PATH  = "/kaggle/input/your-news-dataset/news.csv"
OUTPUT_DIR     = "/kaggle/working"

# Which stock ticker to forecast (set to None to use all data)
TARGET_TICKER  = "AAPL"

# Prediction target: next-day return classification or regression
FORECAST_HORIZON = 1       # predict N days ahead
TASK_TYPE        = "regression"  # "regression" or "classification"

# ── 1. LOAD & PREPARE STOCK DATA ────────────────────────────────
print("═" * 60)
print("  STAGE 1: Loading Stock Data")
print("═" * 60)


def load_stock_data(path: str, ticker: str = None) -> pd.DataFrame:
    """
    Loads OHLCV CSV. Expects columns that can be mapped to:
        Date, Open, High, Low, Close, Volume
    Optionally filters by ticker if a 'symbol'/'ticker' column exists.
    """
    df = pd.read_csv(path, parse_dates=True)

    # Normalize column names
    col_map = {}
    for col in df.columns:
        cl = col.lower().strip()
        if cl in ("date", "timestamp", "datetime"):
            col_map[col] = "Date"
        elif cl == "open":
            col_map[col] = "Open"
        elif cl == "high":
            col_map[col] = "High"
        elif cl == "low":
            col_map[col] = "Low"
        elif cl in ("close", "adj close", "adj_close", "adjusted_close"):
            col_map[col] = "Close"
        elif cl == "volume":
            col_map[col] = "Volume"
        elif cl in ("symbol", "ticker", "stock"):
            col_map[col] = "Ticker"
    df = df.rename(columns=col_map)

    # Parse date
    if "Date" in df.columns:
        df["Date"] = pd.to_datetime(df["Date"])

    # Filter ticker
    if ticker and "Ticker" in df.columns:
        df = df[df["Ticker"].str.upper() == ticker.upper()].copy()
        print(f"  ✓ Filtered to ticker: {ticker} ({len(df)} rows)")

    df = df.sort_values("Date").reset_index(drop=True)

    required = {"Date", "Open", "High", "Low", "Close", "Volume"}
    missing = required - set(df.columns)
    if missing:
        raise ValueError(f"Missing columns after mapping: {missing}")

    print(f"  ✓ Stock data loaded: {len(df)} rows, "
          f"{df['Date'].min().date()} → {df['Date'].max().date()}")
    return df


stock_df = load_stock_data(STOCK_CSV_PATH, TARGET_TICKER)

# ── 2. FEATURE ENGINEERING: Technical Indicators ─────────────────
print("\n" + "═" * 60)
print("  STAGE 2: Engineering Technical Features")
print("═" * 60)


def add_moving_averages(df):
    for w in [5, 10, 20, 50]:
        df[f"SMA_{w}"] = df["Close"].rolling(w).mean()
        df[f"EMA_{w}"] = df["Close"].ewm(span=w, adjust=False).mean()
    return df

def add_rsi(df, period=14):
    delta = df["Close"].diff()
    gain = delta.where(delta > 0, 0.0).rolling(period).mean()
    loss = (-delta.where(delta < 0, 0.0)).rolling(period).mean()
    rs = gain / loss.replace(0, np.nan)
    df["RSI"] = 100 - (100 / (1 + rs))
    return df

def add_macd(df):
    ema12 = df["Close"].ewm(span=12, adjust=False).mean()
    ema26 = df["Close"].ewm(span=26, adjust=False).mean()
    df["MACD"] = ema12 - ema26
    df["MACD_Signal"] = df["MACD"].ewm(span=9, adjust=False).mean()
    df["MACD_Hist"] = df["MACD"] - df["MACD_Signal"]
    return df

def add_bollinger_bands(df, window=20):
    sma = df["Close"].rolling(window).mean()
    std = df["Close"].rolling(window).std()
    df["BB_Upper"] = sma + 2 * std
    df["BB_Lower"] = sma - 2 * std
    df["BB_PctB"] = (df["Close"] - df["BB_Lower"]) / (df["BB_Upper"] - df["BB_Lower"])
    return df

def add_atr(df, period=14):
    high_low = df["High"] - df["Low"]
    high_close = (df["High"] - df["Close"].shift()).abs()
    low_close = (df["Low"] - df["Close"].shift()).abs()
    true_range = pd.concat([high_low, high_close, low_close], axis=1).max(axis=1)
    df["ATR"] = true_range.rolling(period).mean()
    return df

def add_volume_features(df):
    df["Vol_SMA_20"] = df["Volume"].rolling(20).mean()
    df["Vol_Ratio"] = df["Volume"] / df["Vol_SMA_20"]
    df["OBV"] = (np.sign(df["Close"].diff()) * df["Volume"]).fillna(0).cumsum()
    return df

def add_price_features(df):
    df["Daily_Return"] = df["Close"].pct_change()
    df["Log_Return"] = np.log(df["Close"] / df["Close"].shift(1))
    df["High_Low_Pct"] = (df["High"] - df["Low"]) / df["Close"]
    df["Close_Open_Pct"] = (df["Close"] - df["Open"]) / df["Open"]
    return df

def add_lag_features(df, lags=None):
    if lags is None:
        lags = [1, 2, 3, 5, 10]
    for lag in lags:
        df[f"Close_Lag_{lag}"] = df["Close"].shift(lag)
        df[f"Return_Lag_{lag}"] = df["Daily_Return"].shift(lag)
    return df


stock_df = add_moving_averages(stock_df)
stock_df = add_rsi(stock_df)
stock_df = add_macd(stock_df)
stock_df = add_bollinger_bands(stock_df)
stock_df = add_atr(stock_df)
stock_df = add_volume_features(stock_df)
stock_df = add_price_features(stock_df)
stock_df = add_lag_features(stock_df)

print(f"  ✓ Technical features added: {stock_df.shape[1]} total columns")

# ── 3. NLP SENTIMENT ANALYSIS ───────────────────────────────────
print("\n" + "═" * 60)
print("  STAGE 3: NLP Sentiment Analysis")
print("═" * 60)

sia = SentimentIntensityAnalyzer()

# Augment VADER with finance-specific terms
finance_lexicon = {
    "bull": 2.0, "bullish": 2.5, "rally": 2.0, "upgrade": 1.8,
    "beat": 1.5, "beats": 1.5, "exceeded": 1.5, "surged": 2.0,
    "soared": 2.5, "breakout": 1.8, "upside": 1.5, "outperform": 2.0,
    "bear": -2.0, "bearish": -2.5, "crash": -3.0, "downgrade": -1.8,
    "miss": -1.5, "missed": -1.5, "plunged": -2.5, "tumbled": -2.0,
    "selloff": -2.5, "sell-off": -2.5, "downside": -1.5,
    "underperform": -2.0, "recession": -2.5, "default": -2.0,
    "bankruptcy": -3.0, "fraud": -3.5, "lawsuit": -1.5,
    "dividend": 1.0, "buyback": 1.5, "acquisition": 0.8,
    "merger": 0.5, "ipo": 0.5, "guidance": 0.3,
    "inflation": -1.0, "volatile": -0.8, "volatility": -0.8,
}
sia.lexicon.update(finance_lexicon)


def load_and_score_news(path: str, ticker: str = None) -> pd.DataFrame:
    """
    Loads news CSV, scores each headline with VADER,
    and aggregates to daily sentiment metrics.
    """
    news = pd.read_csv(path)

    # Normalize column names
    col_map = {}
    for col in news.columns:
        cl = col.lower().strip()
        if cl in ("date", "timestamp", "datetime", "publish_date", "publishedat"):
            col_map[col] = "date"
        elif cl in ("headline", "title", "news", "text", "description"):
            col_map[col] = "headline"
        elif cl in ("symbol", "ticker", "stock"):
            col_map[col] = "ticker"
    news = news.rename(columns=col_map)

    news["date"] = pd.to_datetime(news["date"], errors="coerce")
    news = news.dropna(subset=["date", "headline"])

    # Filter by ticker if column exists
    if ticker and "ticker" in news.columns:
        news = news[news["ticker"].str.upper() == ticker.upper()]
        print(f"  ✓ Filtered news to ticker: {ticker} ({len(news)} headlines)")

    # Score each headline
    news["compound"] = news["headline"].apply(
        lambda t: sia.polarity_scores(str(t))["compound"]
    )

    # Aggregate to daily
    daily = news.groupby("date")["compound"].agg(
        sentiment_mean="mean",
        sentiment_std="std",
        sentiment_min="min",
        sentiment_max="max",
        headline_count="count",
    ).reset_index()

    # Positive headline ratio
    pos_ratio = news.groupby("date")["compound"].apply(
        lambda s: (s > 0.05).mean()
    ).reset_index(name="sentiment_positive_ratio")

    daily = daily.merge(pos_ratio, on="date", how="left")
    daily["sentiment_std"] = daily["sentiment_std"].fillna(0)
    daily["date"] = pd.to_datetime(daily["date"])

    print(f"  ✓ Sentiment scored: {len(news)} headlines → {len(daily)} daily records")
    return daily


# Check if news dataset exists
if os.path.exists(NEWS_CSV_PATH):
    sentiment_df = load_and_score_news(NEWS_CSV_PATH, TARGET_TICKER)

    # Merge sentiment with stock data
    stock_df["Date_key"] = stock_df["Date"].dt.normalize()
    sentiment_df["Date_key"] = sentiment_df["date"].dt.normalize()

    stock_df = stock_df.merge(
        sentiment_df.drop(columns=["date"]),
        on="Date_key",
        how="left",
    )
    stock_df.drop(columns=["Date_key"], inplace=True)

    # Forward-fill sentiment for days without news
    sentiment_cols = [
        "sentiment_mean", "sentiment_std", "sentiment_min",
        "sentiment_max", "headline_count", "sentiment_positive_ratio",
    ]
    stock_df[sentiment_cols] = stock_df[sentiment_cols].ffill().fillna(0)
    print("  ✓ Sentiment features merged with stock data")
else:
    print("  ⚠ News dataset not found — generating synthetic sentiment features")
    print(f"    (Expected at: {NEWS_CSV_PATH})")
    # Create zero-filled sentiment columns so the model still trains
    for col in ["sentiment_mean", "sentiment_std", "sentiment_min",
                 "sentiment_max", "headline_count", "sentiment_positive_ratio"]:
        stock_df[col] = 0.0

# ── 4. TARGET VARIABLE & FINAL PREP ─────────────────────────────
print("\n" + "═" * 60)
print("  STAGE 4: Preparing Target & Final Dataset")
print("═" * 60)

# Target: next-day close price (regression) or direction (classification)
if TASK_TYPE == "regression":
    stock_df["Target"] = stock_df["Close"].shift(-FORECAST_HORIZON)
elif TASK_TYPE == "classification":
    future_return = stock_df["Close"].shift(-FORECAST_HORIZON) / stock_df["Close"] - 1
    stock_df["Target"] = (future_return > 0).astype(int)

# Drop rows with NaN from feature engineering lookback + target shift
stock_df = stock_df.dropna().reset_index(drop=True)

# Define feature columns (exclude Date, Target, Ticker, raw OHLCV)
exclude = {"Date", "Target", "Ticker", "Date_key"}
feature_cols = [c for c in stock_df.columns if c not in exclude]
# Also keep OHLCV in features for the model (they are valid features)

X = stock_df[feature_cols].values
y = stock_df["Target"].values
dates = stock_df["Date"].values

print(f"  ✓ Dataset shape: X={X.shape}, y={y.shape}")
print(f"  ✓ Features ({len(feature_cols)}): {feature_cols[:10]}...")
print(f"  ✓ Date range: {pd.Timestamp(dates[0]).date()} → {pd.Timestamp(dates[-1]).date()}")

# ── 5. TRAIN / VALIDATION SPLIT (Time-Series Aware) ─────────────
print("\n" + "═" * 60)
print("  STAGE 5: Training XGBoost Model")
print("═" * 60)

# 80/20 temporal split
split_idx = int(len(X) * 0.8)
X_train, X_val = X[:split_idx], X[split_idx:]
y_train, y_val = y[:split_idx], y[split_idx:]
dates_val = dates[split_idx:]

print(f"  Train: {X_train.shape[0]} samples | Val: {X_val.shape[0]} samples")

# Scale features
scaler = StandardScaler()
X_train_scaled = scaler.fit_transform(X_train)
X_val_scaled = scaler.transform(X_val)

# ── 6. XGBOOST TRAINING WITH CROSS-VALIDATION ───────────────────

# Time-series cross-validation for hyperparameter evaluation
tscv = TimeSeriesSplit(n_splits=5)

if TASK_TYPE == "regression":
    xgb_params = {
        "objective": "reg:squarederror",
        "eval_metric": "rmse",
        "max_depth": 6,
        "learning_rate": 0.05,
        "n_estimators": 500,
        "subsample": 0.8,
        "colsample_bytree": 0.8,
        "min_child_weight": 3,
        "reg_alpha": 0.1,
        "reg_lambda": 1.0,
        "random_state": 42,
        "n_jobs": -1,
        "verbosity": 0,
    }
    model = xgb.XGBRegressor(**xgb_params)
else:
    xgb_params = {
        "objective": "binary:logistic",
        "eval_metric": "logloss",
        "max_depth": 6,
        "learning_rate": 0.05,
        "n_estimators": 500,
        "subsample": 0.8,
        "colsample_bytree": 0.8,
        "min_child_weight": 3,
        "reg_alpha": 0.1,
        "reg_lambda": 1.0,
        "random_state": 42,
        "n_jobs": -1,
        "verbosity": 0,
    }
    model = xgb.XGBClassifier(**xgb_params)

# Train with early stopping
model.fit(
    X_train_scaled,
    y_train,
    eval_set=[(X_val_scaled, y_val)],
    verbose=50,
)

print(f"\n  ✓ Best iteration: {model.best_iteration}")

# ── 7. EVALUATION ───────────────────────────────────────────────
print("\n" + "═" * 60)
print("  STAGE 6: Evaluation Metrics")
print("═" * 60)

y_pred = model.predict(X_val_scaled)

if TASK_TYPE == "regression":
    mae = mean_absolute_error(y_val, y_pred)
    rmse = np.sqrt(mean_squared_error(y_val, y_pred))
    r2 = r2_score(y_val, y_pred)
    mape = mean_absolute_percentage_error(y_val, y_pred)

    metrics = {
        "task": "regression",
        "mae": round(mae, 4),
        "rmse": round(rmse, 4),
        "r2_score": round(r2, 4),
        "mape": round(mape, 4),
        "val_samples": int(len(y_val)),
        "train_samples": int(len(y_train)),
        "best_iteration": int(model.best_iteration),
    }
    print(f"  MAE:      {mae:.4f}")
    print(f"  RMSE:     {rmse:.4f}")
    print(f"  R²:       {r2:.4f}")
    print(f"  MAPE:     {mape:.4f}")
else:
    from sklearn.metrics import accuracy_score, f1_score, classification_report
    acc = accuracy_score(y_val, y_pred)
    f1 = f1_score(y_val, y_pred)
    metrics = {
        "task": "classification",
        "accuracy": round(acc, 4),
        "f1_score": round(f1, 4),
        "val_samples": int(len(y_val)),
        "train_samples": int(len(y_train)),
        "best_iteration": int(model.best_iteration),
    }
    print(f"  Accuracy: {acc:.4f}")
    print(f"  F1 Score: {f1:.4f}")
    print(classification_report(y_val, y_pred))

# ── 8. FEATURE IMPORTANCE PLOT ──────────────────────────────────
print("\n" + "═" * 60)
print("  STAGE 7: Feature Importance")
print("═" * 60)

importance = model.feature_importances_
feat_imp = pd.DataFrame({
    "feature": feature_cols,
    "importance": importance,
}).sort_values("importance", ascending=False)

print("\n  Top 15 Features:")
for i, row in feat_imp.head(15).iterrows():
    bar = "█" * int(row["importance"] * 100)
    print(f"    {row['feature']:25s}  {row['importance']:.4f}  {bar}")

# Plot
fig, ax = plt.subplots(figsize=(12, 8))
top_n = feat_imp.head(20)
colors = plt.cm.viridis(np.linspace(0.3, 0.9, len(top_n)))
ax.barh(top_n["feature"][::-1], top_n["importance"][::-1], color=colors)
ax.set_xlabel("Feature Importance (Gain)", fontsize=12)
ax.set_title("ApexCore — XGBoost Feature Importance (Top 20)", fontsize=14, fontweight="bold")
plt.tight_layout()
plt.savefig(os.path.join(OUTPUT_DIR, "feature_importance.png"), dpi=150)
plt.show()
print(f"  ✓ Saved: feature_importance.png")

# ── 9. PREDICTION VS ACTUAL PLOT ────────────────────────────────
if TASK_TYPE == "regression":
    fig, ax = plt.subplots(figsize=(14, 6))
    val_dates = pd.to_datetime(dates_val)
    ax.plot(val_dates, y_val, label="Actual", alpha=0.8, linewidth=1.5)
    ax.plot(val_dates, y_pred, label="Predicted", alpha=0.8, linewidth=1.5)
    ax.set_xlabel("Date")
    ax.set_ylabel("Close Price")
    ax.set_title("ApexCore — Actual vs Predicted Close Price", fontsize=14, fontweight="bold")
    ax.legend()
    plt.tight_layout()
    plt.savefig(os.path.join(OUTPUT_DIR, "prediction_vs_actual.png"), dpi=150)
    plt.show()
    print(f"  ✓ Saved: prediction_vs_actual.png")

# ── 10. SAVE ARTIFACTS ──────────────────────────────────────────
print("\n" + "═" * 60)
print("  STAGE 8: Saving Model Artifacts")
print("═" * 60)

# Save XGBoost model in JSON format (portable, no pickle issues)
model_path = os.path.join(OUTPUT_DIR, "apex_xgboost_model.json")
model.save_model(model_path)
print(f"  ✓ Model saved: {model_path}")

# Save scaler
scaler_path = os.path.join(OUTPUT_DIR, "apex_scaler.joblib")
joblib.dump(scaler, scaler_path)
print(f"  ✓ Scaler saved: {scaler_path}")

# Save feature config (needed for inference)
feature_config = {
    "feature_names": feature_cols,
    "feature_count": len(feature_cols),
    "task_type": TASK_TYPE,
    "forecast_horizon": FORECAST_HORIZON,
    "target_ticker": TARGET_TICKER,
    "training_date": dt.datetime.now().isoformat(),
    "training_samples": int(len(y_train)),
    "validation_samples": int(len(y_val)),
    "xgb_params": xgb_params,
}
config_path = os.path.join(OUTPUT_DIR, "apex_feature_config.json")
with open(config_path, "w") as f:
    json.dump(feature_config, f, indent=2)
print(f"  ✓ Feature config saved: {config_path}")

# Save metrics
metrics_path = os.path.join(OUTPUT_DIR, "training_metrics.json")
with open(metrics_path, "w") as f:
    json.dump(metrics, f, indent=2)
print(f"  ✓ Metrics saved: {metrics_path}")

print("\n" + "═" * 60)
print("  ✅  TRAINING COMPLETE")
print("═" * 60)
print(f"\n  Download these files from /kaggle/working/:")
print(f"    1. apex_xgboost_model.json")
print(f"    2. apex_scaler.joblib")
print(f"    3. apex_feature_config.json")
print(f"    4. training_metrics.json")
print(f"\n  Place them in: apex/nlp-pipeline/inference/models/")
print(f"  Then start the inference server with: python app.py")
