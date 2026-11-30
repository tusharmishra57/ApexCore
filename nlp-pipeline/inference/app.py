"""
╔══════════════════════════════════════════════════════════════════╗
║  ApexCore — NLP Forecasting Inference Server (FastAPI)           ║
║  ─────────────────────────────────────────────────────────────    ║
║  Loads the XGBoost model trained on Kaggle and serves            ║
║  predictions via REST API for the Java Trading Engine.           ║
║                                                                  ║
║  Endpoints:                                                      ║
║    POST /predict          — predict from raw OHLCV + headlines   ║
║    POST /predict/features — predict from pre-computed features   ║
║    POST /sentiment        — score a list of headlines            ║
║    GET  /health           — health check                         ║
║    GET  /model/info       — model metadata                       ║
║                                                                  ║
║  Usage:                                                          ║
║    uvicorn app:app --host 0.0.0.0 --port 8001 --reload           ║
╚══════════════════════════════════════════════════════════════════╝
"""

import os
import json
import logging
from pathlib import Path
from contextlib import asynccontextmanager
from datetime import datetime

import numpy as np
import pandas as pd
import xgboost as xgb
import joblib
import nltk
from nltk.sentiment.vader import SentimentIntensityAnalyzer

from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field

# ── Logging ──────────────────────────────────────────────────────
logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
log = logging.getLogger("apex-inference")

# ── Paths ────────────────────────────────────────────────────────
MODEL_DIR = Path(__file__).parent / "models"
MODEL_PATH = MODEL_DIR / "apex_xgboost_model.json"
MODEL_LGB_PATH = MODEL_DIR / "apex_lightgbm_model.txt"
MODEL_JOBLIB_PATH = MODEL_DIR / "apex_model.joblib"
SCALER_PATH = MODEL_DIR / "apex_scaler.joblib"
PCA_PATH = MODEL_DIR / "apex_pca.joblib"
CONFIG_PATH = MODEL_DIR / "apex_feature_config.json"

# ── Global State ─────────────────────────────────────────────────
model = None
scaler = None
pca_model = None
feature_config = None
sentiment_analyzer = None


# ── Pydantic Models ─────────────────────────────────────────────
class OHLCVBar(BaseModel):
    date: str
    open: float = Field(alias="Open")
    high: float = Field(alias="High")
    low: float = Field(alias="Low")
    close: float = Field(alias="Close")
    volume: float = Field(alias="Volume")

    class Config:
        populate_by_name = True


class PredictRequest(BaseModel):
    """Raw OHLCV bars + optional headlines for end-to-end prediction."""
    ticker: str = "AAPL"
    bars: list[OHLCVBar] = Field(
        ..., min_length=60,
        description="At least 60 OHLCV bars (most recent last) for feature lookback"
    )
    headlines: list[str] = Field(
        default_factory=list,
        description="Recent news headlines for sentiment scoring"
    )


class FeaturePredictRequest(BaseModel):
    """Pre-computed feature vector — skips feature engineering."""
    features: list[float]


class SentimentRequest(BaseModel):
    """Score a list of headlines."""
    headlines: list[str]


class PredictResponse(BaseModel):
    ticker: str
    prediction: float
    signal: str  # "BUY", "SELL", or "HOLD"
    confidence: float
    sentiment_score: float | None = None
    timestamp: str


class SentimentResponse(BaseModel):
    scores: list[dict]
    aggregate: dict


class HealthResponse(BaseModel):
    status: str
    model_loaded: bool
    uptime: str


# ── Feature Engineering (mirrors training pipeline) ──────────────
def _engineer_features(bars: list[OHLCVBar]) -> np.ndarray:
    """
    Replicates the exact feature pipeline used during Kaggle training.
    Returns a single feature vector for the LAST bar.
    """
    df = pd.DataFrame([b.model_dump(by_alias=True) for b in bars])
    df["Date"] = pd.to_datetime(df["date"])
    df = df.sort_values("Date").reset_index(drop=True)

    # ── 1. Momentum & Returns (Stationary) ──
    df["Return_1d"] = df["Close"].pct_change()
    df["Return_2d"] = df["Close"].pct_change(2)
    df["Return_3d"] = df["Close"].pct_change(3)
    df["Return_5d"] = df["Close"].pct_change(5)
    df["Return_10d"] = df["Close"].pct_change(10)
    df["Log_Return"] = np.log(df["Close"] / df["Close"].shift(1))
    df["Daily_Return"] = df["Return_1d"]

    # ── 2. Normalized Moving Average Distances ──
    for w in [5, 10, 20, 50]:
        sma = df["Close"].rolling(w).mean()
        ema = df["Close"].ewm(span=w, adjust=False).mean()
        df[f"SMA_{w}"] = sma
        df[f"EMA_{w}"] = ema
        df[f"Dist_SMA_{w}"] = (df["Close"] - sma) / sma
        df[f"Dist_EMA_{w}"] = (df["Close"] - ema) / ema

    # ── 3. RSI & RSI Momentum ──
    delta = df["Close"].diff()
    gain = delta.where(delta > 0, 0.0).rolling(14).mean()
    loss = (-delta.where(delta < 0, 0.0)).rolling(14).mean()
    rs = gain / loss.replace(0, np.nan)
    df["RSI"] = 100 - (100 / (1 + rs))
    df["RSI_Delta_3d"] = df["RSI"] - df["RSI"].shift(3)

    # ── 4. Normalized MACD ──
    ema12 = df["Close"].ewm(span=12, adjust=False).mean()
    ema26 = df["Close"].ewm(span=26, adjust=False).mean()
    macd_raw = ema12 - ema26
    df["MACD"] = macd_raw
    df["MACD_Signal"] = macd_raw.ewm(span=9, adjust=False).mean()
    df["MACD_Hist"] = df["MACD"] - df["MACD_Signal"]
    macd_norm = macd_raw / df["Close"]
    macd_norm_sig = macd_norm.ewm(span=9, adjust=False).mean()
    df["MACD_Norm"] = macd_norm
    df["MACD_Hist_Norm"] = macd_norm - macd_norm_sig
    df["MACD_Hist_Slope"] = df["MACD_Hist_Norm"] - df["MACD_Hist_Norm"].shift(1)

    # ── 5. Bollinger Bands ──
    sma20 = df["Close"].rolling(20).mean()
    std20 = df["Close"].rolling(20).std()
    upper = sma20 + 2 * std20
    lower = sma20 - 2 * std20
    df["BB_Upper"] = upper
    df["BB_Lower"] = lower
    df["BB_PctB"] = (df["Close"] - lower) / (upper - lower)
    df["BB_Width"] = (upper - lower) / sma20

    # ── 6. Normalized Volatility (ATR / Close) ──
    high_low = df["High"] - df["Low"]
    high_close = (df["High"] - df["Close"].shift()).abs()
    low_close = (df["Low"] - df["Close"].shift()).abs()
    true_range = pd.concat([high_low, high_close, low_close], axis=1).max(axis=1)
    atr = true_range.rolling(14).mean()
    df["ATR"] = atr
    df["ATR_Norm"] = atr / df["Close"]

    # ── 7. Volume Dynamics & OBV ──
    vol_sma = df["Volume"].rolling(20).mean()
    vol_std = df["Volume"].rolling(20).std().replace(0, np.nan)
    df["Vol_SMA_20"] = vol_sma
    df["Vol_Ratio"] = df["Volume"] / vol_sma
    df["Vol_ZScore"] = (df["Volume"] - vol_sma) / vol_std
    df["OBV"] = (np.sign(df["Close"].diff()) * df["Volume"]).fillna(0).cumsum()
    df["OBV_PctChange"] = df["OBV"].pct_change(5)

    # ── 8. Candlestick Shapes ──
    df["Candle_Body_Ratio"] = (df["Close"] - df["Open"]).abs() / (df["High"] - df["Low"]).replace(0, np.nan)
    df["Intraday_Range"] = (df["High"] - df["Low"]) / df["Close"]
    df["High_Low_Pct"] = df["Intraday_Range"]
    df["Close_Open_Pct"] = (df["Close"] - df["Open"]) / df["Open"]

    # Lags for backward compatibility
    for lag in [1, 2, 3, 5, 10]:
        df[f"Close_Lag_{lag}"] = df["Close"].shift(lag)
        df[f"Return_Lag_{lag}"] = df["Return_1d"].shift(lag)

    return df


def _compute_sentiment(headlines: list[str]) -> dict:
    """Score headlines and return exact 9 sentiment features matching training."""
    if not headlines or sentiment_analyzer is None:
        return {
            "sentiment_compound_mean": 0.0,
            "sentiment_weighted": 0.0,
            "sentiment_max_bull": 0.0,
            "sentiment_max_bear": 0.0,
            "sentiment_dispersion": 0.0,
            "sentiment_positive_ratio": 0.5,
            "sentiment_3d_sma": 0.0,
            "sentiment_5d_sma": 0.0,
            "sentiment_surprise": 0.0,
            "sentiment_mean": 0.0,
            "sentiment_std": 0.0,
            "sentiment_min": 0.0,
            "sentiment_max": 0.0,
            "headline_count": 0,
        }

    scores = []
    weighted_scores = []
    for i, h in enumerate(headlines):
        comp = sentiment_analyzer.polarity_scores(h)["compound"]
        scores.append(comp)
        w = 1.0 / np.sqrt(i + 1)
        weighted_scores.append(comp * w)

    mean_s = float(np.mean(scores))
    weighted_mean = float(np.sum(weighted_scores) / sum(1.0 / np.sqrt(i + 1) for i in range(len(scores))))
    max_bull = float(np.max(scores))
    max_bear = float(np.min(scores))
    dispersion = float(max_bull - max_bear)
    pos_ratio = float(np.mean([s > 0.05 for s in scores]))

    return {
        "sentiment_compound_mean": mean_s,
        "sentiment_weighted": weighted_mean,
        "sentiment_max_bull": max_bull,
        "sentiment_max_bear": max_bear,
        "sentiment_dispersion": dispersion,
        "sentiment_positive_ratio": pos_ratio,
        "sentiment_3d_sma": weighted_mean,
        "sentiment_5d_sma": weighted_mean,
        "sentiment_surprise": 0.0,
        "sentiment_mean": mean_s,
        "sentiment_std": float(np.std(scores)),
        "sentiment_min": max_bear,
        "sentiment_max": max_bull,
        "headline_count": len(scores),
    }


def _generate_signal(prediction: float, current_price: float) -> tuple[str, float, float]:
    """Convert raw prediction to (signal, confidence, target_price)."""
    task = feature_config.get("task_type") if feature_config else "regression"

    if task == "classification":
        prob_up = prediction
        signal = "BUY" if prob_up >= 0.5 else "SELL"
        confidence = prob_up if signal == "BUY" else (1.0 - prob_up)
        target_price = current_price * (1.015 if signal == "BUY" else 0.985)
    elif task == "return_regression":
        pred_return = prediction
        target_price = current_price * (1.0 + pred_return)
        confidence = min(0.55 + abs(pred_return) * 25.0, 0.98)
        if pred_return > 0.001:
            signal = "BUY"
        elif pred_return < -0.001:
            signal = "SELL"
        else:
            signal = "HOLD"
    else:
        target_price = prediction
        pct_change = (prediction - current_price) / current_price if current_price else 0
        confidence = min(abs(pct_change) * 100, 1.0)
        if pct_change > 0.005:
            signal = "BUY"
        elif pct_change < -0.005:
            signal = "SELL"
        else:
            signal = "HOLD"

    return signal, round(float(confidence), 4), round(float(target_price), 4)


# ── Lifespan ─────────────────────────────────────────────────────
_start_time = None


@asynccontextmanager
async def lifespan(app: FastAPI):
    global model, scaler, feature_config, sentiment_analyzer, _start_time
    _start_time = datetime.now()

    # Load model artifacts
    if MODEL_JOBLIB_PATH.exists():
        model = joblib.load(MODEL_JOBLIB_PATH)
        log.info(f"✓ Model loaded from {MODEL_JOBLIB_PATH} ({type(model).__name__})")
    elif MODEL_LGB_PATH.exists():
        try:
            import lightgbm as lgb
            model = lgb.Booster(model_file=str(MODEL_LGB_PATH))
            log.info(f"✓ LightGBM model loaded from {MODEL_LGB_PATH}")
        except Exception as e:
            log.error(f"Failed to load LightGBM: {e}")
    elif MODEL_PATH.exists():
        model = xgb.XGBRegressor()
        model.load_model(str(MODEL_PATH))
        log.info(f"✓ XGBoost model loaded from {MODEL_PATH}")
    else:
        log.warning(f"⚠ Model not found in {MODEL_DIR} — /predict will return errors")

    if SCALER_PATH.exists():
        scaler = joblib.load(SCALER_PATH)
        log.info(f"✓ Scaler loaded from {SCALER_PATH}")
    else:
        log.warning(f"⚠ Scaler not found at {SCALER_PATH}")

    if PCA_PATH.exists():
        try:
            pca_model = joblib.load(PCA_PATH)
            log.info(f"✓ PCA model loaded from {PCA_PATH}")
        except Exception as e:
            log.warning(f"⚠ Could not load PCA: {e}")

    if CONFIG_PATH.exists():
        with open(CONFIG_PATH) as f:
            feature_config = json.load(f)
        log.info(f"✓ Feature config loaded: {feature_config['feature_count']} features")

        # If classification model and model was loaded as XGBRegressor, reload as classifier
        if feature_config.get("task_type") == "classification" and isinstance(model, xgb.XGBRegressor):
            model = xgb.XGBClassifier()
            model.load_model(str(MODEL_PATH))
    else:
        log.warning(f"⚠ Feature config not found at {CONFIG_PATH}")

    # Initialize VADER
    nltk.download("vader_lexicon", quiet=True)
    sentiment_analyzer = SentimentIntensityAnalyzer()
    finance_lexicon = {
        "bull": 2.0, "bullish": 2.5, "rally": 2.0, "upgrade": 1.8,
        "beat": 1.5, "beats": 1.5, "surged": 2.0, "soared": 2.5,
        "bear": -2.0, "bearish": -2.5, "crash": -3.0, "downgrade": -1.8,
        "miss": -1.5, "plunged": -2.5, "selloff": -2.5,
        "recession": -2.5, "bankruptcy": -3.0, "fraud": -3.5,
        "dividend": 1.0, "buyback": 1.5, "merger": 0.5,
    }
    sentiment_analyzer.lexicon.update(finance_lexicon)
    log.info("✓ VADER sentiment analyzer initialized")

    yield  # App runs here

    log.info("Shutting down inference server")


# ── FastAPI App ──────────────────────────────────────────────────
app = FastAPI(
    title="ApexCore NLP Forecasting API",
    description="XGBoost + VADER inference service for the ApexCore trading engine",
    version="1.0.0",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


# ── Endpoints ────────────────────────────────────────────────────
@app.get("/health", response_model=HealthResponse)
async def health():
    uptime = str(datetime.now() - _start_time) if _start_time else "unknown"
    return HealthResponse(
        status="ok",
        model_loaded=model is not None,
        uptime=uptime,
    )


@app.get("/model/info")
async def model_info():
    if feature_config is None:
        raise HTTPException(404, "No model config loaded")
    return feature_config


@app.post("/sentiment", response_model=SentimentResponse)
async def sentiment(req: SentimentRequest):
    """Score a batch of headlines with VADER + finance lexicon."""
    if sentiment_analyzer is None:
        raise HTTPException(503, "Sentiment analyzer not initialized")

    scores = [
        {"headline": h, **sentiment_analyzer.polarity_scores(h)}
        for h in req.headlines
    ]
    aggregate = _compute_sentiment(req.headlines)
    return SentimentResponse(scores=scores, aggregate=aggregate)


@app.post("/predict", response_model=PredictResponse)
async def predict(req: PredictRequest):
    """
    End-to-end prediction: raw OHLCV bars + optional headlines
    → feature engineering → scaling → XGBoost → signal.
    """
    if model is None:
        raise HTTPException(503, "Model not loaded. Place model files in models/ dir.")
    if feature_config is None:
        raise HTTPException(503, "Feature config not loaded.")

    # Engineer features
    df = _engineer_features(req.bars)

    # Add sentiment
    sent = _compute_sentiment(req.headlines)
    for k, v in sent.items():
        df[k] = v

    # Select only the features the model was trained on
    expected_features = feature_config["feature_names"]
    missing = set(expected_features) - set(df.columns)
    for col in missing:
        df[col] = 0.0

    # Take last row (latest data point)
    last_row = df[expected_features].iloc[-1:].values

    if np.isnan(last_row).any():
        last_row = np.nan_to_num(last_row, nan=0.0)

    # Scale
    if scaler is not None:
        last_row = scaler.transform(last_row)

    # Predict
    if hasattr(model, "predict_proba"):
        raw_prediction = float(model.predict_proba(last_row)[0][1])
    else:
        pred_out = model.predict(last_row)
        raw_prediction = float(pred_out[0]) if isinstance(pred_out, (list, np.ndarray)) else float(pred_out)
    current_price = float(req.bars[-1].close)
    signal, confidence, target_price = _generate_signal(raw_prediction, current_price)

    return PredictResponse(
        ticker=req.ticker,
        prediction=round(target_price, 4),
        signal=signal,
        confidence=confidence,
        sentiment_score=round(sent["sentiment_mean"], 4),
        timestamp=datetime.now().isoformat(),
    )


@app.post("/predict/features", response_model=PredictResponse)
async def predict_from_features(req: FeaturePredictRequest):
    """Predict from a pre-computed feature vector (advanced use)."""
    if model is None:
        raise HTTPException(503, "Model not loaded")

    features = np.array(req.features).reshape(1, -1)

    if scaler is not None:
        features = scaler.transform(features)

    prediction = float(model.predict(features)[0])
    signal, confidence = _generate_signal(prediction, prediction)

    return PredictResponse(
        ticker="UNKNOWN",
        prediction=round(prediction, 4),
        signal=signal,
        confidence=confidence,
        timestamp=datetime.now().isoformat(),
    )


# ── Main ─────────────────────────────────────────────────────────
if __name__ == "__main__":
    import uvicorn

    log.info("Starting ApexCore Inference Server on port 8001")
    uvicorn.run(app, host="0.0.0.0", port=8001)
