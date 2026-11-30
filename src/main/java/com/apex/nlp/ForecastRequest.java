package com.apex.nlp;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Request payload sent to the FastAPI NLP Inference Service (/predict).
 */
public record ForecastRequest(
        @JsonProperty("ticker") String ticker,
        @JsonProperty("bars") List<OHLCVBar> bars,
        @JsonProperty("headlines") List<String> headlines
) {
    public record OHLCVBar(
            @JsonProperty("date") String date,
            @JsonProperty("Open") double open,
            @JsonProperty("High") double high,
            @JsonProperty("Low") double low,
            @JsonProperty("Close") double close,
            @JsonProperty("Volume") double volume
    ) {}
}
