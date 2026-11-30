# 🧠 ApexCore — NLP Stock Forecasting & Kaggle Pipeline

This module is the machine learning & sentiment forecasting brain for **ApexCore**. It combines:
1. **Technical Indicators** (RSI, MACD, Bollinger Bands, ATR, OBV, Lagged Returns)
2. **Financial NLP Sentiment** (VADER Lexicon augmented with Wall Street sentiment terms)
3. **Gradient Boosting Model** (XGBoost Regressor / Classifier)
4. **FastAPI Microservice** (REST endpoints for real-time inference)
5. **Spring Boot Integration** (Java 21 `RestClient` and automated AI trade routing)

---

## 📂 Directory Structure

```
nlp-pipeline/
├── kaggle/
│   ├── apex_forecasting_training.py       # Standalone script for Kaggle code cells
│   └── apex_forecasting_kaggle_notebook.ipynb # 1-click ready Jupyter Notebook for Kaggle
├── features/
│   ├── technical_indicators.py            # Pure pandas TA feature engineering
│   ├── sentiment_analyzer.py              # Financial VADER sentiment engine
│   └── __init__.py
├── inference/
│   ├── app.py                             # FastAPI prediction microservice
│   ├── mock_model_generator.py            # Local quickstart generator (no Kaggle needed)
│   ├── requirements.txt                   # Inference dependencies
│   └── models/                            # Destination for trained artifacts
│       ├── apex_xgboost_model.json
│       ├── apex_scaler.joblib
│       └── apex_feature_config.json
└── README.md
```

---

## 🏆 Part 1: Kaggle Training Workflow

You can train this model on Kaggle using free cloud compute (GPU or multi-core CPU).

### Recommended Kaggle Datasets:
- **Stock Price Data:**
  - Search: *"Stock Market Dataset"* (e.g. `jacksoncrow/stock-market-dataset` containing daily OHLCV for AAPL, TSLA, etc.)
  - Or use any Yahoo Finance export CSV.
- **News Sentiment Data:**
  - Search: *"Daily Financial News for 6000+ Stocks"* (e.g. `miguelaenlle/massive-stock-news-analysis-db-for-nlp`)

### Step-by-Step Instructions:
1. Open **[Kaggle](https://www.kaggle.com)** and click **+ New Notebook**.
2. **Add Datasets**: Click **+ Add Input** on the right sidebar and search for the stock and financial news datasets above.
3. **Upload the Notebook**:
   - Click `File -> Import Notebook` and upload [`apex_forecasting_kaggle_notebook.ipynb`](./kaggle/apex_forecasting_kaggle_notebook.ipynb).
   - Alternatively, copy-paste the contents of [`apex_forecasting_training.py`](./kaggle/apex_forecasting_training.py) into a code cell.
4. **Set Paths**:
   Verify the paths in Cell 2 match your input data (e.g. `/kaggle/input/...`).
5. **Run All Cells**:
   The notebook will:
   - Compute moving averages, RSI, MACD, Bollinger Bands, ATR, OBV, and lags.
   - Run VADER sentiment scoring on the news headlines.
   - Train an XGBoost model using an 80/20 chronological time-series split.
   - Plot actual vs. predicted prices and feature importance.
6. **Download Artifacts**:
   From the right panel under `/kaggle/working/`, download:
   - `apex_xgboost_model.json`
   - `apex_scaler.joblib`
   - `apex_feature_config.json`
7. **Copy to Project**:
   Place those 3 files inside `apex/nlp-pipeline/inference/models/`.

---

## ⚡ Part 2: Quickstart (Local Testing Without Kaggle)

If you want to run and test the FastAPI server and Java engine immediately before finishing the Kaggle run:

1. Install inference dependencies:
   ```bash
   pip install -r nlp-pipeline/inference/requirements.txt
   ```
2. Generate baseline mock artifacts:
   ```bash
   python nlp-pipeline/inference/mock_model_generator.py
   ```
3. Start the FastAPI inference service:
   ```bash
   cd nlp-pipeline/inference
   uvicorn app:app --port 8001 --reload
   ```

---

## 🌐 Part 3: API Reference

### 1. Python Inference Service (`http://localhost:8001`)

- **Health Check:**
  ```bash
  curl http://localhost:8001/health
  ```
- **Sentiment Scoring:**
  ```bash
  curl -X POST http://localhost:8001/sentiment \
       -H "Content-Type: application/json" \
       -d '{"headlines": ["Apple beats Q4 revenue expectations with record iPhone sales", "Tech stocks plunge amid inflation fears"]}'
  ```
- **Predict Signal:**
  ```bash
  curl -X POST http://localhost:8001/predict \
       -H "Content-Type: application/json" \
       -d '{
         "ticker": "AAPL",
         "bars": [ ... 60 OHLCV objects ... ],
         "headlines": ["Apple surges on strong earnings"]
       }'
  ```

---

### 2. Java Spring Boot Endpoints (`http://localhost:8080`)

ApexCore has built-in endpoints connecting directly to the NLP pipeline:

- **Check NLP Service Status:**
  ```bash
  curl http://localhost:8080/api/forecast/health
  ```
- **Proxy Predict:**
  ```bash
  curl -X POST http://localhost:8080/api/forecast/predict \
       -H "Content-Type: application/json" \
       -d '{ ... payload ... }'
  ```
- **Automated Algorithmic Execution:**
  ```bash
  curl -X POST "http://localhost:8080/api/forecast/auto-trade?quantity=15.0&minConfidence=0.65" \
       -H "Content-Type: application/json" \
       -d '{ ... payload ... }'
  ```
  *When a BUY or SELL signal exceeds the confidence threshold, ApexCore automatically submits a MARKET order into the Virtual-Thread Matching Engine and logs an append-only transaction in the double-entry Ledger.*

---

## ☁️ Render Deployment

The repository-root `render.yaml` defines two Render web services:

1. **`apex-app`** builds the React UI into the Spring Boot application and serves the UI, REST API, and WebSocket from one URL.
2. **`apex-inference`** runs the FastAPI model service. The Blueprint connects it to the app over Render's private network.

Before creating the Blueprint, have a PostgreSQL database ready. Enter its JDBC URL, username, and password when Render prompts for `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. For Neon, the JDBC URL should include `?sslmode=require`. Rotate any database password previously committed in the project. Render generates `APEX_AUTH_SECRET` automatically; do not replace it with a checked-in value.

The free web-service filesystem is ephemeral, so the trading engine's local WAL/order-book recovery data is not preserved across restarts or redeploys. User and ledger records stored in PostgreSQL persist. Free services can also sleep when idle and take time to wake up; use paid services and persistent storage if continuous availability or WAL recovery is required.
