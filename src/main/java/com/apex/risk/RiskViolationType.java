package com.apex.risk;

/**
 * Enumeration of all risk and pre-trade guardrail violation types.
 */
public enum RiskViolationType {
    FAT_FINGER_MAX_QUANTITY("Order quantity exceeds the maximum allowable single-order limit"),
    FAT_FINGER_MAX_NOTIONAL("Order notional value exceeds the maximum allowable single-order dollar limit"),
    PRICE_BAND_EXCEEDED("Order limit price exceeds allowable price collar bands relative to market reference price"),
    ORDER_RATE_LIMIT_EXCEEDED("Order submission rate exceeds the per-symbol or global throttling limit"),
    CIRCUIT_BREAKER_HALTED("Trading in this instrument is currently halted due to a volatility circuit breaker"),
    KILL_SWITCH_ACTIVE("Trading is temporarily disabled due to an active emergency kill switch"),
    AI_CONFIDENCE_TOO_LOW("AI forecast confidence is below the minimum required execution threshold"),
    AI_EXPOSURE_LIMIT_EXCEEDED("Cumulative daily AI trade allocation for this instrument or portfolio has been exhausted"),
    STALE_DATA_DETECTED("Market or news data is stale or insufficient for algorithmic decision-making"),
    INSUFFICIENT_POSITION("SELL order quantity exceeds the trader's net held position (short selling prohibited)");

    private final String defaultDescription;

    RiskViolationType(String defaultDescription) {
        this.defaultDescription = defaultDescription;
    }

    public String getDefaultDescription() {
        return defaultDescription;
    }
}
