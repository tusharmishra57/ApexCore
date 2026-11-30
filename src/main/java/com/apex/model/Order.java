package com.apex.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Represents a Limit or Market order in the matching engine.
 *
 * <p>Design decisions:
 * <ul>
 *   <li>{@link BigDecimal} for price/quantity — eliminates IEEE-754 floating-point
 *       rounding errors that are fatal in financial systems.</li>
 *   <li>{@code remainingQuantity} is the only mutable field; the engine decrements
 *       it on partial fills while {@code originalQuantity} stays immutable for audit.</li>
 *   <li>Timestamp captures nanosecond-precision submission time for price-time
 *       priority tiebreaking at the same price level.</li>
 * </ul>
 */
public class Order {

    private final String id;
    private final String symbol;
    private final Side side;
    private final OrderType orderType;
    private final BigDecimal price;
    private final BigDecimal originalQuantity;
    private BigDecimal remainingQuantity;
    private OrderStatus status;
    private final Instant timestamp;
    private final String traderId;

    public Order(String symbol, Side side, OrderType orderType,
                 BigDecimal price, BigDecimal quantity) {
        this(symbol, side, orderType, price, quantity, "DEFAULT_TRADER");
    }

    public Order(String symbol, Side side, OrderType orderType,
                 BigDecimal price, BigDecimal quantity, String traderId) {
        this.id = UUID.randomUUID().toString();
        this.symbol = symbol;
        this.side = side;
        this.orderType = orderType;
        this.price = price;
        this.originalQuantity = quantity;
        this.remainingQuantity = quantity;
        this.status = OrderStatus.NEW;
        this.timestamp = Instant.now();
        this.traderId = traderId != null ? traderId : "DEFAULT_TRADER";
    }

    /** Constructor with explicit ID — used for WAL replay and testing. */
    public Order(String id, String symbol, Side side, OrderType orderType,
                 BigDecimal price, BigDecimal quantity, Instant timestamp) {
        this(id, symbol, side, orderType, price, quantity, timestamp, "DEFAULT_TRADER");
    }

    public Order(String id, String symbol, Side side, OrderType orderType,
                 BigDecimal price, BigDecimal quantity, Instant timestamp, String traderId) {
        this.id = id;
        this.symbol = symbol;
        this.side = side;
        this.orderType = orderType;
        this.price = price;
        this.originalQuantity = quantity;
        this.remainingQuantity = quantity;
        this.status = OrderStatus.NEW;
        this.timestamp = timestamp;
        this.traderId = traderId != null ? traderId : "DEFAULT_TRADER";
    }

    // ── Getters ──────────────────────────────────────────────────────

    public String getId()                   { return id; }
    public String getSymbol()               { return symbol; }
    public Side getSide()                   { return side; }
    public OrderType getOrderType()         { return orderType; }
    public BigDecimal getPrice()            { return price; }
    public BigDecimal getOriginalQuantity() { return originalQuantity; }
    public BigDecimal getRemainingQuantity() { return remainingQuantity; }
    public OrderStatus getStatus()          { return status; }
    public Instant getTimestamp()            { return timestamp; }
    public String getTraderId()             { return traderId; }

    // ── Mutators (engine-internal) ───────────────────────────────────

    public void decrementQuantity(BigDecimal filled) {
        this.remainingQuantity = this.remainingQuantity.subtract(filled);
        this.status = this.remainingQuantity.signum() == 0
                ? OrderStatus.FILLED
                : OrderStatus.PARTIALLY_FILLED;
    }

    public void cancel() {
        this.status = OrderStatus.CANCELLED;
    }

    @Override
    public String toString() {
        return "Order{id='%s', %s %s %s @ %s, qty=%s/%s, status=%s}".formatted(
                id, side, orderType, symbol, price, remainingQuantity, originalQuantity, status);
    }
}
