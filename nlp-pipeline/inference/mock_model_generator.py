"""
ApexCore — Local Quickstart Mock Model Generator
=================================================
Generates baseline model artifacts so you can run and test
the FastAPI inference server and Java Core immediately
before or alongside training on Kaggle.

Usage:
    python mock_model_generator.py
"""

import os
import json
from pathlib import Path
import numpy as np
import pandas as pd
import xgboost as xgb
from sklearn.preprocessing import StandardScaler
import joblib

# Target dir
MODEL_DIR = Path(__file__).parent / "models"
MODEL_DIR.mkdir(parents=True, exist_ok=True)

print("⚡ Generating baseline mock model for local testing...")

# 1. Synthetic dataset
np.random.seed(42)
n_samples = 200
dates = pd.date_range(end=pd.Timestamp.now(), periods=n_samples, freq="D")
base_price = 180.0 + np.cumsum(np.random.normal(0.1, 1.5, n_samples))

df = pd.DataFrame({
    "Date": dates,
    "Open": base_price + np.random.normal(0, 0.5, n_samples),
    "High": base_price + np.random.uniform(0.5, 2.0, n_samples),
    "Low": base_price - np.random.uniform(0.5, 2.0, n_samples),
    "Close": base_price,
    "Volume": np.random.randint(10_000_000, 50_000_000, n_samples)
})

# 2. Features matching inference app.py
for w in [5, 10, 20, 50]:
    df[f"SMA_{w}"] = df["Close"].rolling(w).mean()
    df[f"EMA_{w}"] = df["Close"].ewm(span=w, adjust=False).mean()

delta = df["Close"].diff()
gain = delta.where(delta > 0, 0.0).rolling(14).mean()
loss = (-delta.where(delta < 0, 0.0)).rolling(14).mean()
rs = gain / loss.replace(0, np.nan)
df["RSI"] = 100 - (100 / (1 + rs))

ema12 = df["Close"].ewm(span=12, adjust=False).mean()
ema26 = df["Close"].ewm(span=26, adjust=False).mean()
df["MACD"] = ema12 - ema26
df["MACD_Signal"] = df["MACD"].ewm(span=9, adjust=False).mean()
df["MACD_Hist"] = df["MACD"] - df["MACD_Signal"]

sma20 = df["Close"].rolling(20).mean()
std20 = df["Close"].rolling(20).std()
df["BB_Upper"] = sma20 + 2 * std20
df["BB_Lower"] = sma20 - 2 * std20
df["BB_PctB"] = (df["Close"] - df["BB_Lower"]) / (df["BB_Upper"] - df["BB_Lower"])

hl = df["High"] - df["Low"]
hc = (df["High"] - df["Close"].shift()).abs()
lc = (df["Low"] - df["Close"].shift()).abs()
df["ATR"] = pd.concat([hl, hc, lc], axis=1).max(axis=1).rolling(14).mean()

df["Vol_SMA_20"] = df["Volume"].rolling(20).mean()
df["Vol_Ratio"] = df["Volume"] / df["Vol_SMA_20"]
df["OBV"] = (np.sign(df["Close"].diff()) * df["Volume"]).fillna(0).cumsum()

df["Daily_Return"] = df["Close"].pct_change()
df["Log_Return"] = np.log(df["Close"] / df["Close"].shift(1))
df["High_Low_Pct"] = (df["High"] - df["Low"]) / df["Close"]
df["Close_Open_Pct"] = (df["Close"] - df["Open"]) / df["Open"]

for lag in [1, 2, 3, 5, 10]:
    df[f"Close_Lag_{lag}"] = df["Close"].shift(lag)
    df[f"Return_Lag_{lag}"] = df["Daily_Return"].shift(lag)

sentiment_cols = [
    "sentiment_mean", "sentiment_std", "sentiment_min",
    "sentiment_max", "headline_count", "sentiment_positive_ratio"
]
for col in sentiment_cols:
    df[col] = 0.0

# Clean NaNs
df = df.dropna().reset_index(drop=True)

feature_cols = [c for c in df.columns if c not in ["Date", "Target", "Ticker"]]
X = df[feature_cols].values
y = df["Close"].shift(-1).fillna(df["Close"].iloc[-1]).values

# Scale & Train
scaler = StandardScaler()
X_scaled = scaler.fit_transform(X)

model = xgb.XGBRegressor(n_estimators=50, max_depth=3, learning_rate=0.1, random_state=42)
model.fit(X_scaled, y)

# Save artifacts
model.save_model(str(MODEL_DIR / "apex_xgboost_model.json"))
joblib.dump(scaler, str(MODEL_DIR / "apex_scaler.joblib"))

config = {
    "feature_names": feature_cols,
    "feature_count": len(feature_cols),
    "task_type": "regression",
    "forecast_horizon": 1,
    "target_ticker": "AAPL"
}
with open(MODEL_DIR / "apex_feature_config.json", "w") as f:
    json.dump(config, f, indent=2)

print("✓ Baseline artifacts created successfully in:")
print(f"  {MODEL_DIR}")
print("  - apex_xgboost_model.json")
print("  - apex_scaler.joblib")
print("  - apex_feature_config.json")
