package com.apex.ledger;

import com.apex.model.Trade;
import com.apex.model.TradeExecutedEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Asynchronous double-entry ledger that listens for {@link TradeExecutedEvent}s
 * and persists ACID-compliant debit/credit records to PostgreSQL.
 *
 * <h3>Decoupling Architecture</h3>
 * <pre>
 *   MatchingEngine (Virtual Thread #1)
 *        │
 *        ├── publishEvent(TradeExecutedEvent)   ◀── synchronous publish
 *        │
 *        └── Spring dispatches to @Async listener on Virtual Thread #N
 *                │
 *                ▼
 *           LedgerService.handleTradeExecutedEvent()
 *                │
 *                ├── Idempotency check (existsByTradeId)
 *                ├── Create 4 double-entry LedgerEntry rows
 *                ├── saveAll() in @Transactional(SERIALIZABLE)
 *                └── Broadcast trade via WebSocket to /topic/trades
 * </pre>
 *
 * <h3>Why @Async + @EventListener instead of Kafka?</h3>
 * <ul>
 *   <li>Zero infrastructure cost (AWS Free Tier constraint)</li>
 *   <li>Sub-millisecond event dispatch (in-process, no network hop)</li>
 *   <li>Virtual Threads handle I/O blocking (JDBC) without consuming
 *       platform threads — effectively infinite concurrency</li>
 *   <li>The WAL provides durability; Spring Events provide decoupling</li>
 * </ul>
 */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private final LedgerRepository ledgerRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final Timer ledgerWriteTimer;
    private final Counter ledgerEntriesCounter;

    public LedgerService(LedgerRepository ledgerRepository,
                         SimpMessagingTemplate messagingTemplate,
                         MeterRegistry meterRegistry) {
        this.ledgerRepository = ledgerRepository;
        this.messagingTemplate = messagingTemplate;

        this.ledgerWriteTimer = Timer.builder("ledger_write_latency")
                .description("Time to persist 4 double-entry records")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(meterRegistry);

        this.ledgerEntriesCounter = Counter.builder("ledger_entries_total")
                .description("Total ledger entries written")
                .register(meterRegistry);
    }

    // ── Async Event Listener ─────────────────────────────────────────

    /**
     * Handles trade execution events asynchronously on a virtual thread.
     *
     * <p>The {@code @Async("virtualThreadExecutor")} annotation ensures this
     * method runs on a separate virtual thread from the matching engine,
     * so database I/O never blocks order matching.
     *
     * <p>The {@code @Transactional(isolation = SERIALIZABLE)} ensures all 4
     * ledger entries are written atomically — either all succeed or all
     * roll back. SERIALIZABLE isolation prevents phantom reads that could
     * violate the accounting equation.
     */
    @Async("virtualThreadExecutor")
    @EventListener
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public void handleTradeExecutedEvent(TradeExecutedEvent event) {
        Trade trade = event.trade();

        ledgerWriteTimer.record(() -> {
            // ── Idempotency Guard ────────────────────────────────────
            // Prevents duplicate writes if the same trade event is
            // delivered twice (e.g., during WAL replay).
            if (ledgerRepository.existsByTradeId(trade.tradeId())) {
                log.warn("Duplicate trade detected, skipping ledger write: {}", trade.tradeId());
                return;
            }

            // ── Double-Entry Bookkeeping ─────────────────────────────
            // Each trade produces exactly 4 entries that maintain the
            // fundamental accounting equation: ΣDebits = ΣCredits

            BigDecimal totalCost = trade.quantity().multiply(trade.price());

            // Buyer receives shares (asset credit)
            LedgerEntry buyerAssetCredit = new LedgerEntry(
                    trade.tradeId(), trade.buyOrderId(), trade.symbol(),
                    EntryType.CREDIT, AssetClass.STOCK,
                    trade.quantity(), trade.price(), trade.sequenceId());

            // Buyer pays cash (cash debit)
            LedgerEntry buyerCashDebit = new LedgerEntry(
                    trade.tradeId(), trade.buyOrderId(), "USD",
                    EntryType.DEBIT, AssetClass.CASH,
                    totalCost, trade.price(), trade.sequenceId());

            // Seller delivers shares (asset debit)
            LedgerEntry sellerAssetDebit = new LedgerEntry(
                    trade.tradeId(), trade.sellOrderId(), trade.symbol(),
                    EntryType.DEBIT, AssetClass.STOCK,
                    trade.quantity(), trade.price(), trade.sequenceId());

            // Seller receives cash (cash credit)
            LedgerEntry sellerCashCredit = new LedgerEntry(
                    trade.tradeId(), trade.sellOrderId(), "USD",
                    EntryType.CREDIT, AssetClass.CASH,
                    totalCost, trade.price(), trade.sequenceId());

            ledgerRepository.saveAll(List.of(
                    buyerAssetCredit, buyerCashDebit,
                    sellerAssetDebit, sellerCashCredit));

            ledgerEntriesCounter.increment(4);

            log.info("LEDGER: 4 entries written for trade {} | {} {} @ {} x{}",
                    trade.tradeId().substring(0, 8),
                    trade.symbol(), trade.buyOrderId().substring(0, 8),
                    trade.price(), trade.quantity());
        });

        // ── WebSocket Broadcast ──────────────────────────────────────
        // Push trade to all connected React clients for real-time feed
        broadcastTrade(trade);
    }

    // ── WebSocket Broadcasting ───────────────────────────────────────

    private void broadcastTrade(Trade trade) {
        try {
            messagingTemplate.convertAndSend("/topic/trades", Map.of(
                    "tradeId", trade.tradeId(),
                    "symbol", trade.symbol(),
                    "price", trade.price(),
                    "quantity", trade.quantity(),
                    "buyOrderId", trade.buyOrderId(),
                    "sellOrderId", trade.sellOrderId(),
                    "timestamp", trade.timestamp().toString()
            ));
        } catch (Exception e) {
            log.warn("WebSocket broadcast failed for trade {}: {}",
                    trade.tradeId(), e.getMessage());
        }
    }

    // ── Query API ────────────────────────────────────────────────────

    /**
     * Returns all ledger entries for a given trade ID.
     */
    @Transactional(readOnly = true)
    public List<LedgerEntry> getEntriesForTrade(String tradeId) {
        return ledgerRepository.findByTradeId(tradeId);
    }

    /**
     * Returns all ledger entries for a given order ID.
     */
    @Transactional(readOnly = true)
    public List<LedgerEntry> getEntriesForOrder(String orderId) {
        return ledgerRepository.findByOrderId(orderId);
    }
}
