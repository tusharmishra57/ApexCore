package com.apex.risk;

import com.apex.model.Trade;
import com.apex.model.TradeExecutedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-Memory Trader Inventory & Position Service.
 *
 * <p>Tracks per-trader held positions and active sell reservations in real-time.
 * Enforces strict pre-trade risk guardrails against unauthorized short-selling / naked shorting.
 *
 * <h3>Position Lifecycle</h3>
 * <ul>
 *   <li><b>Held Position:</b> Total shares physically owned by the trader.</li>
 *   <li><b>Reserved Sell:</b> Shares committed to resting or in-flight SELL orders.</li>
 *   <li><b>Available Position:</b> {@code max(0, heldPosition - reservedSell)}. This is the ceiling for new SELL orders.</li>
 *   <li><b>Fill Settlement:</b> On {@link TradeExecutedEvent}, buyer is credited shares; seller has held and reserved debited.</li>
 * </ul>
 */
@Service
public class PositionService {

    private static final Logger log = LoggerFactory.getLogger(PositionService.class);

    public record PositionDto(
            String symbol,
            BigDecimal heldQuantity,
            BigDecimal reservedQuantity,
            BigDecimal availableQuantity
    ) {}

    public record OrderReservation(
            String orderId,
            String traderId,
            String symbol,
            BigDecimal quantity
    ) {}

    /** Map: traderId -> (symbol -> heldQuantity) */
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, BigDecimal>> heldPositions = new ConcurrentHashMap<>();

    /** Map: traderId -> (symbol -> reservedSellQuantity) */
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, BigDecimal>> reservedSellQuantities = new ConcurrentHashMap<>();

    /** Map: orderId -> OrderReservation */
    private final ConcurrentHashMap<String, OrderReservation> orderReservations = new ConcurrentHashMap<>();

    /** Map: orderId -> traderId (for trade event attribution) */
    private final ConcurrentHashMap<String, String> orderTraderMap = new ConcurrentHashMap<>();

    public PositionService() {
        seedInitialDemoPositions();
    }

    /**
     * Seed institutional demo balances for quick testing & out-of-the-box paper trading.
     */
    public void seedInitialDemoPositions() {
        // trader1 default inventory
        initTraderInventory("trader1", Map.of(
                "AAPL", new BigDecimal("100"),
                "TSLA", new BigDecimal("50"),
                "NVDA", new BigDecimal("200"),
                "MSFT", new BigDecimal("75"),
                "GOOGL", new BigDecimal("100"),
                "AMZN", new BigDecimal("100")
        ));

        // admin supervisor inventory
        initTraderInventory("admin", Map.of(
                "AAPL", new BigDecimal("500"),
                "TSLA", new BigDecimal("500"),
                "NVDA", new BigDecimal("500"),
                "MSFT", new BigDecimal("500"),
                "GOOGL", new BigDecimal("500"),
                "AMZN", new BigDecimal("500")
        ));

        // AI automated trading bot inventory
        initTraderInventory("AI_TRADER", Map.of(
                "AAPL", new BigDecimal("500"),
                "TSLA", new BigDecimal("500"),
                "NVDA", new BigDecimal("500"),
                "MSFT", new BigDecimal("500"),
                "GOOGL", new BigDecimal("500"),
                "AMZN", new BigDecimal("500")
        ));

        // DEFAULT_TRADER fallback inventory
        initTraderInventory("DEFAULT_TRADER", Map.of(
                "AAPL", new BigDecimal("100"),
                "TSLA", new BigDecimal("50"),
                "NVDA", new BigDecimal("100"),
                "MSFT", new BigDecimal("50")
        ));

        log.info("Initialized demo inventory for trader1, admin, AI_TRADER, and DEFAULT_TRADER");
    }

    private void initTraderInventory(String traderId, Map<String, BigDecimal> holdings) {
        ConcurrentHashMap<String, BigDecimal> traderHoldings = heldPositions.computeIfAbsent(traderId, k -> new ConcurrentHashMap<>());
        holdings.forEach((sym, qty) -> traderHoldings.put(sym.toUpperCase(), qty));
    }

    // ── Position Queries ─────────────────────────────────────────────

    public BigDecimal getHeldPosition(String traderId, String symbol) {
        if (traderId == null || symbol == null) return BigDecimal.ZERO;
        Map<String, BigDecimal> traderMap = heldPositions.get(traderId);
        if (traderMap == null) return BigDecimal.ZERO;
        return traderMap.getOrDefault(symbol.toUpperCase(), BigDecimal.ZERO);
    }

    public BigDecimal getReservedSell(String traderId, String symbol) {
        if (traderId == null || symbol == null) return BigDecimal.ZERO;
        Map<String, BigDecimal> traderMap = reservedSellQuantities.get(traderId);
        if (traderMap == null) return BigDecimal.ZERO;
        return traderMap.getOrDefault(symbol.toUpperCase(), BigDecimal.ZERO);
    }

    public BigDecimal getAvailablePosition(String traderId, String symbol) {
        BigDecimal held = getHeldPosition(traderId, symbol);
        BigDecimal reserved = getReservedSell(traderId, symbol);
        BigDecimal avail = held.subtract(reserved);
        return avail.compareTo(BigDecimal.ZERO) > 0 ? avail : BigDecimal.ZERO;
    }

    public PositionDto getPosition(String traderId, String symbol) {
        String sym = symbol.toUpperCase();
        BigDecimal held = getHeldPosition(traderId, sym);
        BigDecimal reserved = getReservedSell(traderId, sym);
        BigDecimal avail = getAvailablePosition(traderId, sym);
        return new PositionDto(sym, held, reserved, avail);
    }

    public Map<String, PositionDto> getAllPositions(String traderId) {
        if (traderId == null) return Collections.emptyMap();
        Map<String, BigDecimal> heldMap = heldPositions.getOrDefault(traderId, new ConcurrentHashMap<>());
        Map<String, BigDecimal> reservedMap = reservedSellQuantities.getOrDefault(traderId, new ConcurrentHashMap<>());

        Map<String, PositionDto> result = new HashMap<>();
        // Include all symbols in held or reserved
        for (String sym : heldMap.keySet()) {
            result.put(sym, getPosition(traderId, sym));
        }
        for (String sym : reservedMap.keySet()) {
            if (!result.containsKey(sym)) {
                result.put(sym, getPosition(traderId, sym));
            }
        }
        return Collections.unmodifiableMap(result);
    }

    // ── Order Reservation & Execution Settlement ─────────────────────

    /**
     * Reserve shares when a SELL order is accepted for matching.
     * Prevents race conditions and multiple orders over-selling the same held shares.
     */
    public void reserveSell(String orderId, String traderId, String symbol, BigDecimal quantity) {
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) return;
        String sym = symbol.toUpperCase();
        String trader = (traderId != null && !traderId.isBlank()) ? traderId : "DEFAULT_TRADER";

        reservedSellQuantities
                .computeIfAbsent(trader, k -> new ConcurrentHashMap<>())
                .compute(sym, (k, current) -> (current == null ? BigDecimal.ZERO : current).add(quantity));

        orderReservations.put(orderId, new OrderReservation(orderId, trader, sym, quantity));
        registerOrderTrader(orderId, trader);

        log.debug("Reserved {} shares of {} for trader {} on order {}", quantity, sym, trader, orderId);
    }

    /**
     * Release reserved sell quantity if an order is cancelled or rejected.
     */
    public void releaseReservation(String orderId) {
        OrderReservation reservation = orderReservations.remove(orderId);
        if (reservation != null && reservation.quantity().compareTo(BigDecimal.ZERO) > 0) {
            reservedSellQuantities
                    .computeIfAbsent(reservation.traderId(), k -> new ConcurrentHashMap<>())
                    .compute(reservation.symbol(), (k, current) -> {
                        if (current == null) return BigDecimal.ZERO;
                        BigDecimal rem = current.subtract(reservation.quantity());
                        return rem.compareTo(BigDecimal.ZERO) > 0 ? rem : BigDecimal.ZERO;
                    });
            log.debug("Released reservation of {} shares for order {}", reservation.quantity(), orderId);
        }
    }

    /**
     * Direct credit to a trader's held position (e.g. after a BUY fill or deposit).
     */
    public void creditHeldPosition(String traderId, String symbol, BigDecimal quantity) {
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) return;
        String sym = symbol.toUpperCase();
        String trader = (traderId != null && !traderId.isBlank()) ? traderId : "DEFAULT_TRADER";

        heldPositions
                .computeIfAbsent(trader, k -> new ConcurrentHashMap<>())
                .compute(sym, (k, current) -> (current == null ? BigDecimal.ZERO : current).add(quantity));

        log.debug("Credited {} shares of {} to trader {}", quantity, sym, trader);
    }

    /**
     * Direct debit to a trader's held position.
     */
    public void debitHeldPosition(String traderId, String symbol, BigDecimal quantity) {
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) return;
        String sym = symbol.toUpperCase();
        String trader = (traderId != null && !traderId.isBlank()) ? traderId : "DEFAULT_TRADER";

        heldPositions
                .computeIfAbsent(trader, k -> new ConcurrentHashMap<>())
                .compute(sym, (k, current) -> {
                    if (current == null) return BigDecimal.ZERO;
                    BigDecimal rem = current.subtract(quantity);
                    return rem.compareTo(BigDecimal.ZERO) > 0 ? rem : BigDecimal.ZERO;
                });

        log.debug("Debited {} shares of {} from trader {}", quantity, sym, trader);
    }

    /**
     * Set explicit held position (for test harnesses or administrative overrides).
     */
    public void setHeldPosition(String traderId, String symbol, BigDecimal quantity) {
        String sym = symbol.toUpperCase();
        String trader = (traderId != null && !traderId.isBlank()) ? traderId : "DEFAULT_TRADER";
        heldPositions
                .computeIfAbsent(trader, k -> new ConcurrentHashMap<>())
                .put(sym, quantity != null ? quantity : BigDecimal.ZERO);
    }

    /**
     * Settle an executed SELL trade: reduce held position and release reservation.
     */
    public void settleExecutedSell(String orderId, String traderId, String symbol, BigDecimal quantity) {
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) return;
        String sym = symbol.toUpperCase();
        String trader = (traderId != null && !traderId.isBlank()) ? traderId : "DEFAULT_TRADER";

        // 1. Debit physically held shares
        debitHeldPosition(trader, sym, quantity);

        // 2. Reduce reserved sell shares
        reservedSellQuantities
                .computeIfAbsent(trader, k -> new ConcurrentHashMap<>())
                .compute(sym, (k, current) -> {
                    if (current == null) return BigDecimal.ZERO;
                    BigDecimal rem = current.subtract(quantity);
                    return rem.compareTo(BigDecimal.ZERO) > 0 ? rem : BigDecimal.ZERO;
                });

        // 3. Update order reservation remaining qty
        orderReservations.computeIfPresent(orderId, (k, existing) -> {
            BigDecimal rem = existing.quantity().subtract(quantity);
            if (rem.compareTo(BigDecimal.ZERO) <= 0) {
                return null; // Remove completed reservation
            }
            return new OrderReservation(existing.orderId(), existing.traderId(), existing.symbol(), rem);
        });

        log.info("Settled SELL execution: trader={} sold {} shares of {} [orderId={}]",
                trader, quantity, sym, orderId);
    }

    // ── Order Trader Attribution ─────────────────────────────────────

    public void registerOrderTrader(String orderId, String traderId) {
        if (orderId != null && traderId != null) {
            orderTraderMap.put(orderId, traderId);
        }
    }

    public String getOrderTrader(String orderId) {
        if (orderId == null) return "DEFAULT_TRADER";
        return orderTraderMap.getOrDefault(orderId, "DEFAULT_TRADER");
    }

    // ── Trade Event Listener ─────────────────────────────────────────

    /**
     * Listens to {@link TradeExecutedEvent} and automatically settles positions
     * for both buyer and seller.
     */
    @EventListener
    public void handleTradeExecutedEvent(TradeExecutedEvent event) {
        Trade trade = event.trade();
        if (trade == null) return;

        String buyerTrader = getOrderTrader(trade.buyOrderId());
        String sellerTrader = getOrderTrader(trade.sellOrderId());

        log.debug("Position settlement event: trade={} buyer={} seller={} qty={} sym={}",
                trade.tradeId(), buyerTrader, sellerTrader, trade.quantity(), trade.symbol());

        // 1. Buyer receives shares (credit)
        creditHeldPosition(buyerTrader, trade.symbol(), trade.quantity());

        // 2. Seller delivers shares (debit held & release reservation)
        settleExecutedSell(trade.sellOrderId(), sellerTrader, trade.symbol(), trade.quantity());
    }
}
