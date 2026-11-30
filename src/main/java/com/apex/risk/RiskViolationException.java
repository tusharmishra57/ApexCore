package com.apex.risk;

import java.time.Instant;

/**
 * Thrown whenever an order or algorithmic action violates a pre-trade guardrail.
 */
public class RiskViolationException extends RuntimeException {

    private final RiskViolationType violationType;
    private final String symbol;
    private final Instant timestamp;

    public RiskViolationException(RiskViolationType violationType, String symbol, String message) {
        super(message);
        this.violationType = violationType;
        this.symbol = symbol;
        this.timestamp = Instant.now();
    }

    public RiskViolationType getViolationType() {
        return violationType;
    }

    public String getSymbol() {
        return symbol;
    }

    public Instant getTimestamp() {
        return timestamp;
    }
}
