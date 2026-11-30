package com.apex.engine;

import com.apex.model.*;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/**
 * Low-latency In-Memory Matching Engine running on Java 21 Virtual Threads.
 *
 * <h3>Architecture</h3>
 * <pre>
 *   REST API ──▶ ConcurrentLinkedQueue (lock-free) ──▶ [Virtual Thread Event Loop]
 *                                                            │
 *                                              ┌─────────────┼─────────────┐
 *                                              ▼             ▼             ▼
 *                                          OrderBook    WAL.append    EventPublisher
 *                                         (TreeMap)     (fsync)     (Spring @Async)
 *                                                                        │
 *                                                                        ▼
 *                                                                  LedgerService
 *                                                                  (PostgreSQL)
 * </pre>
 *
 * <h3>Key Design Decisions</h3>
 * <ul>
 *   <li><b>Single-threaded matching loop on a virtual thread</b> — eliminates
 *       lock contention on the OrderBook. The ConcurrentLinkedQueue is the
 *       only concurrent data structure; everything downstream is sequential.</li>
 *   <li><b>WAL-before-match</b> — every order is persisted to the WAL before
 *       entering the matching loop, guaranteeing recoverability.</li>
 *   <li><b>Event-driven decoupling</b> — trades are published via Spring
 *       ApplicationEvents. The {@code @Async} ledger listener runs on a
 *       separate virtual thread, so database I/O never blocks matching.</li>
 *   <li><b>BigDecimal throughout</b> — no floating-point arithmetic anywhere
 *       in the financial hot path.</li>
 * </ul>
 */
@Service
public class MatchingEngine {

    private static final Logger log = LoggerFactory.getLogger(MatchingEngine.class);

    // ── Dependencies ─────────────────────────────────────────────────

    private final ApplicationEventPublisher eventPublisher;
    private final WriteAheadLog wal;
    private final MeterRegistry meterRegistry;

    // ── Engine State ─────────────────────────────────────────────────

    /** Lock-free queue: REST threads enqueue, matching thread dequeues */
    private final ConcurrentLinkedQueue<Order> incomingOrders = new ConcurrentLinkedQueue<>();

    /** One OrderBook per traded symbol */
    private final ConcurrentHashMap<String, OrderBook> orderBooks = new ConcurrentHashMap<>();

    /** Recent trades (ring buffer for WebSocket broadcast) */
    private final Deque<Trade> recentTrades = new ConcurrentLinkedDeque<>();
    private static final int MAX_RECENT_TRADES = 500;

    private final ExecutorService matchingExecutor;
    private volatile boolean isRunning = true;

    // ── Metrics ──────────────────────────────────────────────────────

    private final Timer matchLatencyTimer;
    private final Counter tradesExecutedCounter;
    private final Counter ordersSubmittedCounter;

    // ── Constructor ──────────────────────────────────────────────────

    public MatchingEngine(ApplicationEventPublisher eventPublisher,
                          WriteAheadLog wal,
                          MeterRegistry meterRegistry) {
        this.eventPublisher = eventPublisher;
        this.wal = wal;
        this.meterRegistry = meterRegistry;

        // Virtual Thread executor — Project Loom
        this.matchingExecutor = Executors.newVirtualThreadPerTaskExecutor();

        // Register Micrometer metrics
        this.matchLatencyTimer = Timer.builder("order_matching_latency_nanoseconds")
                .description("Time to match a single order against the book")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(meterRegistry);

        this.tradesExecutedCounter = Counter.builder("trades_executed_total")
                .description("Total number of trades executed")
                .register(meterRegistry);

        this.ordersSubmittedCounter = Counter.builder("orders_submitted_total")
                .description("Total number of orders submitted")
                .register(meterRegistry);

        // Gauge: number of resting orders across all books
        meterRegistry.gauge("order_book_resting_orders",
                orderBooks,
                books -> books.values().stream().mapToInt(OrderBook::totalOrderCount).sum());

        // Gauge: active virtual threads (JVM-wide)
        meterRegistry.gauge("active_virtual_threads",
                Thread.class,
                t -> (double) Thread.activeCount());
    }

    // ── Lifecycle ────────────────────────────────────────────────────

    @PostConstruct
    public void startEngine() {
        replayWal();
        matchingExecutor.submit(this::matchingLoop);
        log.info("▶ MatchingEngine started on Virtual Thread");
    }

    @PreDestroy
    public void stopEngine() {
        isRunning = false;
        matchingExecutor.shutdown();
        try {
            if (!matchingExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                matchingExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            matchingExecutor.shutdownNow();
        }
        log.info("■ MatchingEngine stopped. Books: {}, Recent trades: {}",
                orderBooks.size(), recentTrades.size());
    }

    // ── Public API ───────────────────────────────────────────────────

    /**
     * Submits an order to the engine. This method is called from REST
     * controller threads and is non-blocking — it writes to the WAL
     * (fsync) and enqueues the order for matching.
     *
     * @return the order with its assigned ID
     */
    public Order submitOrder(Order order) {
        // 1. WAL-first: persist before matching
        wal.appendOrder(order);

        // 2. Enqueue for the matching loop
        incomingOrders.offer(order);
        ordersSubmittedCounter.increment();

        log.debug("Order submitted: {}", order);
        return order;
    }

    /**
     * Returns the OrderBook for a given symbol (creates if absent).
     */
    public OrderBook getOrCreateBook(String symbol) {
        return orderBooks.computeIfAbsent(symbol, OrderBook::new);
    }

    /**
     * Returns a depth snapshot for a symbol.
     */
    public Map<String, Object> getBookDepth(String symbol, int levels) {
        OrderBook book = orderBooks.get(symbol);
        if (book == null) {
            return Map.of("symbol", symbol, "bids", List.of(), "asks", List.of());
        }
        return book.getDepthSnapshot(levels);
    }

    /**
     * Returns the most recent trades (newest first).
     */
    public List<Trade> getRecentTrades(int limit) {
        return recentTrades.stream().limit(limit).toList();
    }

    /**
     * Returns all tracked symbols.
     */
    public Set<String> getActiveSymbols() {
        return Collections.unmodifiableSet(orderBooks.keySet());
    }

    /**
     * Returns the current market reference price for an instrument.
     * Calculated as:
     * 1. Mid-price of current best bid and best ask in the order book.
     * 2. Best bid or best ask if only one side exists.
     * 3. Price of the most recently executed trade for this symbol.
     * Returns null if no market data exists yet.
     */
    public BigDecimal getReferencePrice(String symbol) {
        OrderBook book = orderBooks.get(symbol.toUpperCase());
        if (book != null) {
            BigDecimal bestBid = book.getBestBid();
            BigDecimal bestAsk = book.getBestAsk();
            if (bestBid != null && bestAsk != null) {
                return bestBid.add(bestAsk).divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP);
            }
            if (bestBid != null) return bestBid;
            if (bestAsk != null) return bestAsk;
        }

        // Fallback to most recent trade price
        return recentTrades.stream()
                .filter(t -> t.symbol().equalsIgnoreCase(symbol))
                .findFirst()
                .map(Trade::price)
                .orElse(null);
    }

    /**
     * Cancels all resting orders for a specific symbol (e.g. on kill switch activation).
     */
    public int cancelAllOrdersForSymbol(String symbol) {
        OrderBook book = orderBooks.get(symbol.toUpperCase());
        if (book != null) {
            List<Order> cancelled = book.clearBook();
            log.warn("Emergency kill switch purged {} resting orders in {}", cancelled.size(), symbol.toUpperCase());
            return cancelled.size();
        }
        return 0;
    }

    /**
     * Cancels all resting orders across all order books system-wide.
     */
    public int cancelAllOrdersGlobally() {
        int total = 0;
        for (Map.Entry<String, OrderBook> entry : orderBooks.entrySet()) {
            total += entry.getValue().clearBook().size();
        }
        log.warn("Emergency global kill switch purged {} total resting orders across {} books", total, orderBooks.size());
        return total;
    }

    // ── Matching Loop (Single Virtual Thread) ────────────────────────

    /**
     * The core event loop. Runs on a single virtual thread.
     * Drains the lock-free queue and matches each order against its book.
     *
     * <p>Uses {@code LockSupport.parkNanos} when idle instead of
     * {@code Thread.yield()} to avoid CPU spin-waste on virtual threads.
     */
    private void matchingLoop() {
        Thread.currentThread().setName("apex-matching-loop");
        log.info("Matching loop active on thread: {} (virtual={})",
                Thread.currentThread().getName(),
                Thread.currentThread().isVirtual());

        while (isRunning) {
            Order order = incomingOrders.poll();
            if (order != null) {
                matchLatencyTimer.record(() -> matchOrder(order));
            } else {
                // Park for 100µs when idle — saves CPU without meaningful latency cost
                java.util.concurrent.locks.LockSupport.parkNanos(100_000L);
            }
        }
    }

    // ── Matching Logic ───────────────────────────────────────────────

    private void matchOrder(Order incomingOrder) {
        OrderBook book = getOrCreateBook(incomingOrder.getSymbol());

        if (incomingOrder.getSide() == Side.BUY) {
            matchBuy(incomingOrder, book);
        } else {
            matchSell(incomingOrder, book);
        }
    }

    /**
     * Matches an incoming BUY order against resting SELL orders (asks).
     *
     * Price-time priority: sweep the ask side from lowest price upward.
     * For LIMIT orders, stop when best ask exceeds buy price.
     * For MARKET orders, sweep until filled or book exhausted.
     */
    private void matchBuy(Order buyOrder, OrderBook book) {
        TreeMap<BigDecimal, Deque<Order>> asks = book.getAsks();

        while (buyOrder.getRemainingQuantity().signum() > 0 && !asks.isEmpty()) {
            BigDecimal bestAskPrice = asks.firstKey();

            // LIMIT order: respect price ceiling
            if (buyOrder.getOrderType() == OrderType.LIMIT
                    && buyOrder.getPrice().compareTo(bestAskPrice) < 0) {
                break;
            }

            Deque<Order> askLevel = asks.get(bestAskPrice);
            Order sellOrder = askLevel.peekFirst();

            if (sellOrder == null) {
                asks.remove(bestAskPrice);
                continue;
            }

            // Execute at the resting order's price (price improvement for aggressor)
            BigDecimal tradedQty = buyOrder.getRemainingQuantity()
                    .min(sellOrder.getRemainingQuantity());

            Trade trade = createAndPublishTrade(
                    buyOrder.getId(), sellOrder.getId(),
                    buyOrder.getSymbol(), bestAskPrice, tradedQty);

            // Decrement quantities
            buyOrder.decrementQuantity(tradedQty);
            sellOrder.decrementQuantity(tradedQty);

            // Remove fully filled resting order
            if (sellOrder.getStatus() == OrderStatus.FILLED) {
                askLevel.pollFirst();
                if (askLevel.isEmpty()) {
                    asks.remove(bestAskPrice);
                }
            }
        }

        // Rest unfilled residual on the book (LIMIT only)
        if (buyOrder.getRemainingQuantity().signum() > 0
                && buyOrder.getOrderType() == OrderType.LIMIT) {
            book.addOrder(buyOrder);
        }
    }

    /**
     * Matches an incoming SELL order against resting BUY orders (bids).
     * Mirror logic of {@link #matchBuy}.
     */
    private void matchSell(Order sellOrder, OrderBook book) {
        TreeMap<BigDecimal, Deque<Order>> bids = book.getBids();

        while (sellOrder.getRemainingQuantity().signum() > 0 && !bids.isEmpty()) {
            BigDecimal bestBidPrice = bids.firstKey();

            // LIMIT order: respect price floor
            if (sellOrder.getOrderType() == OrderType.LIMIT
                    && sellOrder.getPrice().compareTo(bestBidPrice) > 0) {
                break;
            }

            Deque<Order> bidLevel = bids.get(bestBidPrice);
            Order buyOrder = bidLevel.peekFirst();

            if (buyOrder == null) {
                bids.remove(bestBidPrice);
                continue;
            }

            BigDecimal tradedQty = sellOrder.getRemainingQuantity()
                    .min(buyOrder.getRemainingQuantity());

            Trade trade = createAndPublishTrade(
                    buyOrder.getId(), sellOrder.getId(),
                    sellOrder.getSymbol(), bestBidPrice, tradedQty);

            sellOrder.decrementQuantity(tradedQty);
            buyOrder.decrementQuantity(tradedQty);

            if (buyOrder.getStatus() == OrderStatus.FILLED) {
                bidLevel.pollFirst();
                if (bidLevel.isEmpty()) {
                    bids.remove(bestBidPrice);
                }
            }
        }

        if (sellOrder.getRemainingQuantity().signum() > 0
                && sellOrder.getOrderType() == OrderType.LIMIT) {
            book.addOrder(sellOrder);
        }
    }

    // ── Trade Creation & Event Publishing ────────────────────────────

    private Trade createAndPublishTrade(String buyOrderId, String sellOrderId,
                                        String symbol, BigDecimal price,
                                        BigDecimal quantity) {
        long seq = wal.nextSequence();
        Trade trade = new Trade(
                UUID.randomUUID().toString(),
                buyOrderId, sellOrderId,
                symbol, price, quantity,
                Instant.now(), seq
        );

        // Persist trade to WAL
        wal.appendTrade(trade);

        // Add to recent trades ring buffer
        recentTrades.addFirst(trade);
        while (recentTrades.size() > MAX_RECENT_TRADES) {
            recentTrades.removeLast();
        }

        // Publish Spring ApplicationEvent (async listeners pick this up)
        eventPublisher.publishEvent(new TradeExecutedEvent(trade));
        tradesExecutedCounter.increment();

        log.info("TRADE EXECUTED: {} {} @ {} x{} [seq={}]",
                symbol, buyOrderId.substring(0, 8) + "↔" + sellOrderId.substring(0, 8),
                price, quantity, seq);

        return trade;
    }

    // ── WAL Replay (Crash Recovery) ──────────────────────────────────

    /**
     * Replays WAL entries to reconstruct the order book state.
     *
     * <p>Strategy: replay all orders, skip trades (they represent
     * already-matched pairs), then remove any orders whose IDs appear
     * in executed trades. This reconstructs exactly the "resting" book state.
     */
    private void replayWal() {
        List<WriteAheadLog.WalEntry> entries = wal.replay();
        if (entries.isEmpty()) return;

        // Collect all traded order IDs
        Set<String> tradedBuyOrderIds = new HashSet<>();
        Set<String> tradedSellOrderIds = new HashSet<>();
        Map<String, BigDecimal> orderFilledQty = new HashMap<>();

        for (WriteAheadLog.WalEntry entry : entries) {
            if (entry.type() == WriteAheadLog.WalEntryType.TRADE) {
                Trade t = entry.trade();
                tradedBuyOrderIds.add(t.buyOrderId());
                tradedSellOrderIds.add(t.sellOrderId());
                // Accumulate filled quantities per order
                orderFilledQty.merge(t.buyOrderId(), t.quantity(), BigDecimal::add);
                orderFilledQty.merge(t.sellOrderId(), t.quantity(), BigDecimal::add);
            }
        }

        // Replay orders, adjusting for partial fills
        int restoredCount = 0;
        for (WriteAheadLog.WalEntry entry : entries) {
            if (entry.type() == WriteAheadLog.WalEntryType.ORDER) {
                Order order = entry.order();
                BigDecimal filled = orderFilledQty.getOrDefault(order.getId(), BigDecimal.ZERO);
                BigDecimal remaining = order.getOriginalQuantity().subtract(filled);

                if (remaining.signum() > 0) {
                    // Reconstruct partially-filled order
                    order.decrementQuantity(filled);
                    OrderBook book = getOrCreateBook(order.getSymbol());
                    book.addOrder(order);
                    restoredCount++;
                }
            }
        }

        log.info("WAL replay restored {} resting orders across {} symbols",
                restoredCount, orderBooks.size());
    }
}
