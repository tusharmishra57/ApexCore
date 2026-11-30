package com.apex.nlp;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Maps the JSON response from the Python NLP Inference Server's
 * POST /predict endpoint.
 *
 * Example response:
 * {
 *   "ticker": "AAPL",
 *   "prediction": 182.45,
 *   "signal": "BUY",
 *   "confidence": 0.73,
 *   "sentiment_score": 0.42,
 *   "timestamp": "2026-10-07T00:30:00"
 * }
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ForecastResponse(
        @JsonProperty("ticker") String ticker,
        @JsonProperty("prediction") double prediction,
        @JsonProperty("signal") String signal,
        @JsonProperty("confidence") double confidence,
        @JsonProperty("sentiment_score") Double sentimentScore,
        @JsonProperty("timestamp") String timestamp
) {
    /** Convenience: is the signal a BUY? */
    public boolean isBuy() {
        return "BUY".equalsIgnoreCase(signal);
    }

    /** Convenience: is the signal a SELL? */
    public boolean isSell() {
        return "SELL".equalsIgnoreCase(signal);
    }
}
