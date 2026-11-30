package com.apex.risk;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Dynamic Risk & Safety Guardrail Parameters for ApexCore.
 * Supports hot-reloading and runtime updates via administrative REST endpoints.
 */
@Component
@ConfigurationProperties(prefix = "apex.risk")
public class RiskParameters {

    /** Maximum allowed quantity in a single order (Fat-Finger Guardrail) */
    private BigDecimal maxOrderQuantity = new BigDecimal("10000");

    /** Maximum allowed notional value ($Price x Qty) in a single order */
    private BigDecimal maxOrderNotional = new BigDecimal("1000000.00");

    /** Maximum allowable price deviation (e.g. 0.10 = ±10%) from market reference price */
    private double priceCollarPercent = 0.10;

    /** Maximum order submission rate per second per symbol (Throttling Guardrail) */
    private int maxOrdersPerSecond = 50;

    /** Rolling window in seconds to detect volatility spikes */
    private int circuitBreakerWindowSeconds = 300;

    /** Price volatility threshold (e.g. 0.08 = 8% move) that triggers a circuit breaker */
    private double circuitBreakerThresholdPercent = 0.08;

    /** Duration in seconds that trading is halted when a circuit breaker trips */
    private int circuitBreakerHaltSeconds = 300;

    /** Minimum required confidence score for automated AI order execution */
    private double aiMinConfidence = 0.65;

    /** Maximum cumulative daily dollar spend for AI auto-trading across the portfolio */
    private BigDecimal aiMaxDailyNotional = new BigDecimal("100000.00");

    /** Minimum number of headlines required for AI news sentiment evaluation */
    private int aiMinHeadlines = 1;

    /** Whether naked short selling is permitted (default: false, strict inventory guardrail) */
    private boolean shortSellingAllowed = false;

    // ── Getters and Setters ──────────────────────────────────────────

    public BigDecimal getMaxOrderQuantity() { return maxOrderQuantity; }
    public void setMaxOrderQuantity(BigDecimal maxOrderQuantity) { this.maxOrderQuantity = maxOrderQuantity; }

    public BigDecimal getMaxOrderNotional() { return maxOrderNotional; }
    public void setMaxOrderNotional(BigDecimal maxOrderNotional) { this.maxOrderNotional = maxOrderNotional; }

    public double getPriceCollarPercent() { return priceCollarPercent; }
    public void setPriceCollarPercent(double priceCollarPercent) { this.priceCollarPercent = priceCollarPercent; }

    public int getMaxOrdersPerSecond() { return maxOrdersPerSecond; }
    public void setMaxOrdersPerSecond(int maxOrdersPerSecond) { this.maxOrdersPerSecond = maxOrdersPerSecond; }

    public int getCircuitBreakerWindowSeconds() { return circuitBreakerWindowSeconds; }
    public void setCircuitBreakerWindowSeconds(int circuitBreakerWindowSeconds) { this.circuitBreakerWindowSeconds = circuitBreakerWindowSeconds; }

    public double getCircuitBreakerThresholdPercent() { return circuitBreakerThresholdPercent; }
    public void setCircuitBreakerThresholdPercent(double circuitBreakerThresholdPercent) { this.circuitBreakerThresholdPercent = circuitBreakerThresholdPercent; }

    public int getCircuitBreakerHaltSeconds() { return circuitBreakerHaltSeconds; }
    public void setCircuitBreakerHaltSeconds(int circuitBreakerHaltSeconds) { this.circuitBreakerHaltSeconds = circuitBreakerHaltSeconds; }

    public double getAiMinConfidence() { return aiMinConfidence; }
    public void setAiMinConfidence(double aiMinConfidence) { this.aiMinConfidence = aiMinConfidence; }

    public BigDecimal getAiMaxDailyNotional() { return aiMaxDailyNotional; }
    public void setAiMaxDailyNotional(BigDecimal aiMaxDailyNotional) { this.aiMaxDailyNotional = aiMaxDailyNotional; }

    public int getAiMinHeadlines() { return aiMinHeadlines; }
    public void setAiMinHeadlines(int aiMinHeadlines) { this.aiMinHeadlines = aiMinHeadlines; }

    public boolean isShortSellingAllowed() { return shortSellingAllowed; }
    public void setShortSellingAllowed(boolean shortSellingAllowed) { this.shortSellingAllowed = shortSellingAllowed; }
}
