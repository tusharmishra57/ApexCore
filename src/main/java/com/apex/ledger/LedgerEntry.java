package com.apex.ledger;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Immutable double-entry ledger row persisted to PostgreSQL.
 *
 * <h3>Append-Only Invariant</h3>
 * This entity is INSERT-only. No {@code UPDATE} or {@code DELETE} operations
 * are ever performed on ledger rows. This is enforced by:
 * <ul>
 *   <li>No setter methods exposed</li>
 *   <li>The {@link LedgerService} uses only {@code repository.save()}</li>
 *   <li>JPA {@code updatable = false} on all columns</li>
 * </ul>
 *
 * <h3>Double-Entry Accounting</h3>
 * Every trade generates exactly 4 ledger entries:
 * <pre>
 *   BUYER  → CREDIT STOCK (receives shares)
 *   BUYER  → DEBIT  CASH  (pays cash)
 *   SELLER → DEBIT  STOCK (delivers shares)
 *   SELLER → CREDIT CASH  (receives cash)
 * </pre>
 *
 * The sum of all DEBIT amounts must always equal the sum of all CREDIT amounts
 * (the fundamental accounting equation).
 */
@Entity
@Table(name = "ledger_entries", indexes = {
    @Index(name = "idx_ledger_trade_id", columnList = "tradeId"),
    @Index(name = "idx_ledger_order_id", columnList = "orderId"),
    @Index(name = "idx_ledger_symbol_ts", columnList = "symbol, timestamp")
})
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Trade that triggered this entry — links all 4 rows of a double-entry set */
    @Column(nullable = false, updatable = false, length = 36)
    private String tradeId;

    /** Order ID of the account holder (buyer or seller) */
    @Column(nullable = false, updatable = false, length = 36)
    private String orderId;

    /** Instrument symbol or "USD" for cash legs */
    @Column(nullable = false, updatable = false, length = 20)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 6)
    private EntryType entryType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 5)
    private AssetClass assetClass;

    /** Amount: shares for STOCK entries, total cost (qty * price) for CASH entries */
    @Column(nullable = false, updatable = false, precision = 19, scale = 8)
    private BigDecimal amount;

    /** Execution price at the time of trade */
    @Column(nullable = false, updatable = false, precision = 19, scale = 8)
    private BigDecimal price;

    /** WAL sequence number for idempotency checks on replay */
    @Column(nullable = false, updatable = false)
    private long walSequenceId;

    @Column(nullable = false, updatable = false)
    private Instant timestamp;

    /** JPA requires a no-arg constructor */
    protected LedgerEntry() {}

    /** All-args constructor used by LedgerService — no setters needed */
    public LedgerEntry(String tradeId, String orderId, String symbol,
                       EntryType entryType, AssetClass assetClass,
                       BigDecimal amount, BigDecimal price,
                       long walSequenceId) {
        this.tradeId = tradeId;
        this.orderId = orderId;
        this.symbol = symbol;
        this.entryType = entryType;
        this.assetClass = assetClass;
        this.amount = amount;
        this.price = price;
        this.walSequenceId = walSequenceId;
        this.timestamp = Instant.now();
    }

    // ── Read-only Getters ────────────────────────────────────────────

    public Long getId()              { return id; }
    public String getTradeId()       { return tradeId; }
    public String getOrderId()       { return orderId; }
    public String getSymbol()        { return symbol; }
    public EntryType getEntryType()  { return entryType; }
    public AssetClass getAssetClass(){ return assetClass; }
    public BigDecimal getAmount()    { return amount; }
    public BigDecimal getPrice()     { return price; }
    public long getWalSequenceId()   { return walSequenceId; }
    public Instant getTimestamp()     { return timestamp; }

    @Override
    public String toString() {
        return "LedgerEntry{tradeId='%s', orderId='%s', %s %s %s amt=%s}".formatted(
                tradeId, orderId, entryType, assetClass, symbol, amount);
    }
}
