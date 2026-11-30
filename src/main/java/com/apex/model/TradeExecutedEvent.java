package com.apex.model;

/**
 * Spring Application Event carrying an executed {@link Trade}.
 *
 * <p>Published synchronously by the MatchingEngine on the caller's
 * virtual thread, then dispatched asynchronously to all
 * {@code @Async @EventListener} handlers (e.g., the Ledger).
 * This decouples the hot matching path from I/O-bound persistence
 * without requiring Kafka or RabbitMQ.
 */
public record TradeExecutedEvent(Trade trade) {}
