package com.apex.risk;

import com.apex.model.Trade;
import com.apex.model.TradeExecutedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Volatility Circuit Breaker Guardrail.
 * Tracks rolling price movements and halts an instrument if price fluctuations exceed
 * volatility limits within a configured time window.
 */
@Service
public class CircuitBreakerManager {

    private static final Logger log = LoggerFactory.getLogger(CircuitBreakerManager.class);

    private final RiskParameters riskParameters;

    /** Rolling trade history per symbol: symbol -> deque of trade records */
    private final ConcurrentHashMap<String, Deque<TradeTick>> tradeHistory = new ConcurrentHashMap<>();

    /** Active halt records per symbol */
    private final ConcurrentHashMap<String, HaltRecord> activeHalts = new ConcurrentHashMap<>();

    public record TradeTick(BigDecimal price, Instant timestamp) {}

    public record HaltRecord(
            String symbol,
            String reason,
            BigDecimal triggerPrice,
            double deviationPercent,
            Instant haltedAt,
            Instant haltUntil
    ) {
        public boolean isExpired() {
            return Instant.now().isAfter(haltUntil);
        }
    }

    public CircuitBreakerManager(RiskParameters riskParameters) {
        this.riskParameters = riskParameters;
    }

    /**
     * Listens for executed trades to check for volatility spikes in real-time.
     */
    @EventListener
    public void onTradeExecuted(TradeExecutedEvent event) {
        recordTrade(event.trade());
    }

    /**
     * Records a trade and evaluates if a circuit breaker halt must be tripped.
     */
    public synchronized void recordTrade(Trade trade) {
        String symbol = trade.symbol().toUpperCase();
        BigDecimal price = trade.price();
        Instant now = trade.timestamp();

        Deque<TradeTick> history = tradeHistory.computeIfAbsent(symbol, s -> new ConcurrentLinkedDeque<>());
        history.addLast(new TradeTick(price, now));

        // Purge trades older than the rolling window
        Instant cutoff = now.minusSeconds(riskParameters.getCircuitBreakerWindowSeconds());
        while (!history.isEmpty() && history.peekFirst().timestamp().isBefore(cutoff)) {
            history.pollFirst();
        }

        // If instrument is already halted, don't re-trip
        if (isHalted(symbol)) {
            return;
        }

        // Evaluate max volatility in current rolling window
        if (history.size() >= 2) {
            BigDecimal minPrice = price;
            BigDecimal maxPrice = price;

            for (TradeTick tick : history) {
                if (tick.price().compareTo(minPrice) < 0) minPrice = tick.price();
                if (tick.price().compareTo(maxPrice) > 0) maxPrice = tick.price();
            }

            if (minPrice.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal diff = maxPrice.subtract(minPrice);
                double swing = diff.divide(minPrice, 6, RoundingMode.HALF_UP).doubleValue();

                if (swing >= riskParameters.getCircuitBreakerThresholdPercent()) {
                    triggerHalt(symbol, price, swing);
                }
            }
        }
    }

    private void triggerHalt(String symbol, BigDecimal triggerPrice, double swing) {
        Instant now = Instant.now();
        Instant until = now.plusSeconds(riskParameters.getCircuitBreakerHaltSeconds());

        HaltRecord halt = new HaltRecord(
                symbol,
                String.format("VOLATILITY_CIRCUIT_BREAKER: Price swung %.2f%% within %ds",
                        swing * 100, riskParameters.getCircuitBreakerWindowSeconds()),
                triggerPrice,
                swing,
                now,
                until
        );

        activeHalts.put(symbol, halt);
        log.warn("🚨 CIRCUIT BREAKER TRIPPED for {}! Trading halted until {}. Details: {}", symbol, until, halt.reason());
    }

    /**
     * Check if a symbol is currently halted. Automatically clears expired halts.
     */
    public boolean isHalted(String symbol) {
        String sym = symbol.toUpperCase();
        HaltRecord halt = activeHalts.get(sym);
        if (halt == null) {
            return false;
        }

        if (halt.isExpired()) {
            activeHalts.remove(sym);
            tradeHistory.remove(sym); // Reset window on resumption
            log.info("✅ CIRCUIT BREAKER EXPIRED for {}. Trading resumed automatically.", sym);
            return false;
        }

        return true;
    }

    /**
     * Returns halt details if instrument is currently halted.
     */
    public Optional<HaltRecord> getHaltRecord(String symbol) {
        if (isHalted(symbol)) {
            return Optional.ofNullable(activeHalts.get(symbol.toUpperCase()));
        }
        return Optional.empty();
    }

    /**
     * Manually resume a halted symbol.
     */
    public void resume(String symbol) {
        String sym = symbol.toUpperCase();
        HaltRecord removed = activeHalts.remove(sym);
        tradeHistory.remove(sym);
        if (removed != null) {
            log.info("✅ CIRCUIT BREAKER MANUALLY CLEARED for {}.", sym);
        }
    }

    public Map<String, HaltRecord> getActiveHalts() {
        // Prune expired before returning
        activeHalts.keySet().forEach(this::isHalted);
        return Map.copyOf(activeHalts);
    }
}
