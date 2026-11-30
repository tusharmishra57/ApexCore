package com.apex.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Immutable record representing an executed trade between two orders.
 *
 * <p>This is both the in-memory representation and the payload
 * carried inside {@link TradeExecutedEvent}. It uses {@link BigDecimal}
 * throughout for financial precision.
 *
 * @param tradeId      Unique trade identifier (UUID)
 * @param buyOrderId   ID of the aggressor or resting buy order
 * @param sellOrderId  ID of the aggressor or resting sell order
 * @param symbol       Traded instrument symbol
 * @param price        Execution price (from resting order)
 * @param quantity     Executed quantity
 * @param timestamp    Execution timestamp (nanosecond precision)
 * @param sequenceId   Monotonic WAL sequence number for crash recovery
 */
public record Trade(
    String tradeId,
    String buyOrderId,
    String sellOrderId,
    String symbol,
    BigDecimal price,
    BigDecimal quantity,
    Instant timestamp,
    long sequenceId
) {}
