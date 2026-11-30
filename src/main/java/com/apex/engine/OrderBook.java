package com.apex.engine;

import com.apex.model.Order;
import com.apex.model.Side;

import java.math.BigDecimal;
import java.util.*;

/**
 * Price-Time Priority Limit Order Book for a single instrument.
 *
 * <h3>Data Structure</h3>
 * <pre>
 *   BIDS (buy side):  TreeMap&lt;BigDecimal, Deque&lt;Order&gt;&gt;  — descending price
 *   ASKS (sell side):  TreeMap&lt;BigDecimal, Deque&lt;Order&gt;&gt;  — ascending price
 * </pre>
 *
 * <p>Within each price level, orders are held in a {@link Deque} (FIFO)
 * providing O(1) insertion/removal and strict time priority.
 * {@code TreeMap} provides O(log N) price-level lookup, which is optimal
 * for a limit order book where N is the number of distinct price levels.
 *
 * <p><b>Thread Safety:</b> This class is NOT thread-safe. The
 * {@link MatchingEngine} serializes all access through a single
 * virtual thread event loop, eliminating lock contention entirely.
 */
public class OrderBook {

    private final String symbol;

    /** Bids sorted highest-first (best bid = firstKey) */
    private final TreeMap<BigDecimal, Deque<Order>> bids =
            new TreeMap<>(Comparator.reverseOrder());

    /** Asks sorted lowest-first (best ask = firstKey) */
    private final TreeMap<BigDecimal, Deque<Order>> asks =
            new TreeMap<>();

    public OrderBook(String symbol) {
        this.symbol = symbol;
    }

    // ── Price Level Access ────────────────────────────────────────────

    public TreeMap<BigDecimal, Deque<Order>> getBids() { return bids; }
    public TreeMap<BigDecimal, Deque<Order>> getAsks() { return asks; }
    public String getSymbol() { return symbol; }

    /**
     * Returns the best (highest) bid price, or {@code null} if bid side is empty.
     */
    public BigDecimal getBestBid() {
        return bids.isEmpty() ? null : bids.firstKey();
    }

    /**
     * Returns the best (lowest) ask price, or {@code null} if ask side is empty.
     */
    public BigDecimal getBestAsk() {
        return asks.isEmpty() ? null : asks.firstKey();
    }

    // ── Order Placement ──────────────────────────────────────────────

    /**
     * Rests an order on the book at its price level (FIFO within level).
     */
    public void addOrder(Order order) {
        TreeMap<BigDecimal, Deque<Order>> book =
                order.getSide() == Side.BUY ? bids : asks;
        book.computeIfAbsent(order.getPrice(), k -> new ArrayDeque<>())
            .addLast(order);
    }

    /**
     * Removes the head order from the given price level.
     * If the level becomes empty, the price level is pruned from the tree.
     */
    public void removeHeadAtLevel(Side side, BigDecimal price) {
        TreeMap<BigDecimal, Deque<Order>> book =
                side == Side.BUY ? bids : asks;
        Deque<Order> level = book.get(price);
        if (level != null) {
            level.pollFirst();
            if (level.isEmpty()) {
                book.remove(price);
            }
        }
    }

    // ── Book Depth Snapshot ──────────────────────────────────────────

    /**
     * Returns a snapshot of the top N price levels for each side.
     * Used by the REST API and WebSocket broadcast.
     */
    public Map<String, Object> getDepthSnapshot(int levels) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("symbol", symbol);
        snapshot.put("bids", extractLevels(bids, levels));
        snapshot.put("asks", extractLevels(asks, levels));
        snapshot.put("bestBid", getBestBid());
        snapshot.put("bestAsk", getBestAsk());
        return snapshot;
    }

    private List<Map<String, Object>> extractLevels(
            TreeMap<BigDecimal, Deque<Order>> book, int maxLevels) {
        List<Map<String, Object>> result = new ArrayList<>();
        int count = 0;
        for (Map.Entry<BigDecimal, Deque<Order>> entry : book.entrySet()) {
            if (count++ >= maxLevels) break;
            BigDecimal totalQty = entry.getValue().stream()
                    .map(Order::getRemainingQuantity)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            result.add(Map.of(
                    "price", entry.getKey(),
                    "quantity", totalQty,
                    "orderCount", entry.getValue().size()
            ));
        }
        return result;
    }

    /**
     * Cancels and clears all resting orders from the book.
     * Used by emergency kill switches and market resets.
     */
    public List<Order> clearBook() {
        List<Order> cleared = new ArrayList<>();
        bids.values().forEach(deque -> {
            deque.forEach(Order::cancel);
            cleared.addAll(deque);
        });
        asks.values().forEach(deque -> {
            deque.forEach(Order::cancel);
            cleared.addAll(deque);
        });
        bids.clear();
        asks.clear();
        return cleared;
    }

    /**
     * Total number of resting orders on both sides.
     */
    public int totalOrderCount() {
        return bids.values().stream().mapToInt(Deque::size).sum()
             + asks.values().stream().mapToInt(Deque::size).sum();
    }
}
