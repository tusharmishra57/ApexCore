package com.apex.api;

import com.apex.model.OrderStatus;
import com.apex.model.OrderType;
import com.apex.model.Side;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Outbound order response returned after submission.
 */
public record OrderResponse(
    String orderId,
    String symbol,
    Side side,
    OrderType orderType,
    BigDecimal price,
    BigDecimal originalQuantity,
    BigDecimal remainingQuantity,
    OrderStatus status,
    Instant timestamp
) {}
