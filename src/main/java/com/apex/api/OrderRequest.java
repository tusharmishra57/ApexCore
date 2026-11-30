package com.apex.api;

import com.apex.model.OrderType;
import com.apex.model.Side;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;

/**
 * Inbound order submission request from the REST API.
 *
 * @param symbol    Instrument symbol (e.g., "AAPL", "TSLA")
 * @param side      BUY or SELL
 * @param orderType LIMIT or MARKET
 * @param price     Limit price (required for LIMIT orders, ignored for MARKET)
 * @param quantity  Order quantity (must be positive)
 */
public record OrderRequest(

    @NotBlank(message = "Symbol is required")
    @Size(min = 1, max = 20, message = "Symbol must be 1-20 characters")
    String symbol,

    @NotNull(message = "Side is required (BUY or SELL)")
    Side side,

    @NotNull(message = "Order type is required (LIMIT or MARKET)")
    OrderType orderType,

    @DecimalMin(value = "0.00000001", message = "Price must be positive")
    BigDecimal price,

    @NotNull(message = "Quantity is required")
    @DecimalMin(value = "0.00000001", message = "Quantity must be positive")
    BigDecimal quantity,

    String traderId

) {
    /** Overloaded constructor for 5 parameters — preserving backward compatibility */
    public OrderRequest(String symbol, Side side, OrderType orderType, BigDecimal price, BigDecimal quantity) {
        this(symbol, side, orderType, price, quantity, null);
    }
}
