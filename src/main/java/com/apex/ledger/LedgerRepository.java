package com.apex.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Append-only repository for ledger entries.
 * Only {@code save()} / {@code saveAll()} should be used — never {@code delete()}.
 */
@Repository
public interface LedgerRepository extends JpaRepository<LedgerEntry, Long> {

    /**
     * Check if a trade has already been persisted (idempotency guard).
     * Prevents duplicate ledger writes on WAL replay or event redelivery.
     */
    boolean existsByTradeId(String tradeId);

    /**
     * Find all ledger entries for a given trade (should return exactly 4).
     */
    List<LedgerEntry> findByTradeId(String tradeId);

    /**
     * Find all entries for a given order (across all trades it participated in).
     */
    List<LedgerEntry> findByOrderId(String orderId);

    /**
     * Returns the highest WAL sequence ID that has been persisted.
     * Used during crash recovery to determine the replay watermark.
     */
    LedgerEntry findTopByOrderByWalSequenceIdDesc();
}
