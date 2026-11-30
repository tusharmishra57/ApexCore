package com.apex.risk;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * High-performance, lock-free rate limiter for order submissions.
 * Prevents runaway loops, flood attacks, and malfunctioning algorithmic clients.
 */
@Component
public class OrderRateLimiter {

    private final RiskParameters riskParameters;

    /** Tracks order counts per second per symbol */
    private final ConcurrentHashMap<String, RateCounter> symbolCounters = new ConcurrentHashMap<>();

    private static class RateCounter {
        final AtomicLong currentSecond = new AtomicLong(0);
        final AtomicInteger count = new AtomicInteger(0);

        boolean tryAcquire(int limit) {
            long nowSec = Instant.now().getEpochSecond();
            long currentSec = currentSecond.get();

            if (nowSec != currentSec) {
                if (currentSecond.compareAndSet(currentSec, nowSec)) {
                    count.set(1);
                    return true;
                }
            }

            int currentCount = count.incrementAndGet();
            return currentCount <= limit;
        }

        int getCurrentCount() {
            return count.get();
        }
    }

    public OrderRateLimiter(RiskParameters riskParameters) {
        this.riskParameters = riskParameters;
    }

    /**
     * Checks if the order rate for a given symbol is within allowable thresholds.
     *
     * @return true if allowed; false if throttled
     */
    public boolean checkRate(String symbol) {
        int limit = riskParameters.getMaxOrdersPerSecond();
        if (limit <= 0) return true; // Disabled

        RateCounter counter = symbolCounters.computeIfAbsent(symbol.toUpperCase(), s -> new RateCounter());
        return counter.tryAcquire(limit);
    }
}
