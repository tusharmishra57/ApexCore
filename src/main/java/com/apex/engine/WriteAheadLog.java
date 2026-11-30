package com.apex.engine;

import com.apex.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Append-only Write-Ahead Log for 100% state reconstruction after crashes.
 *
 * <h3>Protocol</h3>
 * <ol>
 *   <li>Every submitted order is serialized to JSON and appended to the WAL
 *       <em>before</em> it enters the matching engine.</li>
 *   <li>Executed trades are also appended with a monotonic sequence ID.</li>
 *   <li>On startup, the WAL is replayed in order to reconstruct the full
 *       order book and trade history.</li>
 * </ol>
 *
 * <h3>File Format</h3>
 * One JSON object per line (JSONL). Each line starts with a type discriminator:
 * <pre>
 *   {"type":"ORDER","payload":{...}}
 *   {"type":"TRADE","payload":{...}}
 * </pre>
 *
 * <p>The file is opened in append mode with {@code StandardOpenOption.SYNC}
 * to force OS-level fsync on every write, preventing data loss on power failure.
 */
@Component
public class WriteAheadLog {

    private static final Logger log = LoggerFactory.getLogger(WriteAheadLog.class);

    private final ObjectMapper mapper;
    private final Path walFilePath;
    private final AtomicLong sequenceCounter = new AtomicLong(0);
    private BufferedWriter writer;

    public WriteAheadLog(@Value("${apex.wal.directory:./data/wal}") String walDirectory) {
        this.mapper = new ObjectMapper();
        this.mapper.registerModule(new JavaTimeModule());
        this.walFilePath = Path.of(walDirectory, "apexcore.wal");
    }

    @PostConstruct
    public void init() throws IOException {
        Files.createDirectories(walFilePath.getParent());
        this.writer = new BufferedWriter(new OutputStreamWriter(
                Files.newOutputStream(walFilePath,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND,
                        StandardOpenOption.SYNC),
                StandardCharsets.UTF_8));
        log.info("WAL initialized at {}", walFilePath.toAbsolutePath());
    }

    // ── Write Operations ─────────────────────────────────────────────

    /**
     * Appends an order submission to the WAL. Must be called BEFORE
     * the order enters the matching engine.
     *
     * @return the WAL sequence number assigned to this entry
     */
    public synchronized long appendOrder(Order order) {
        long seq = sequenceCounter.incrementAndGet();
        try {
            Map<String, Object> entry = Map.of(
                    "type", "ORDER",
                    "seq", seq,
                    "payload", Map.of(
                            "id", order.getId(),
                            "symbol", order.getSymbol(),
                            "side", order.getSide().name(),
                            "orderType", order.getOrderType().name(),
                            "price", order.getPrice().toPlainString(),
                            "quantity", order.getOriginalQuantity().toPlainString(),
                            "timestamp", order.getTimestamp().toString()
                    )
            );
            writer.write(mapper.writeValueAsString(entry));
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            log.error("CRITICAL: WAL write failed for order {}", order.getId(), e);
            throw new UncheckedIOException("WAL write failure", e);
        }
        return seq;
    }

    /**
     * Appends a trade execution to the WAL.
     *
     * @return the WAL sequence number assigned to this entry
     */
    public synchronized long appendTrade(Trade trade) {
        long seq = sequenceCounter.incrementAndGet();
        try {
            Map<String, Object> entry = Map.of(
                    "type", "TRADE",
                    "seq", seq,
                    "payload", Map.of(
                            "tradeId", trade.tradeId(),
                            "buyOrderId", trade.buyOrderId(),
                            "sellOrderId", trade.sellOrderId(),
                            "symbol", trade.symbol(),
                            "price", trade.price().toPlainString(),
                            "quantity", trade.quantity().toPlainString(),
                            "timestamp", trade.timestamp().toString(),
                            "sequenceId", trade.sequenceId()
                    )
            );
            writer.write(mapper.writeValueAsString(entry));
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            log.error("CRITICAL: WAL write failed for trade {}", trade.tradeId(), e);
            throw new UncheckedIOException("WAL write failure", e);
        }
        return seq;
    }

    // ── Replay (Crash Recovery) ──────────────────────────────────────

    /**
     * Reads all WAL entries and returns them as typed records.
     * Called during startup to reconstruct engine state.
     */
    @SuppressWarnings("unchecked")
    public List<WalEntry> replay() {
        List<WalEntry> entries = new ArrayList<>();

        if (!Files.exists(walFilePath)) {
            log.info("No WAL file found — clean start");
            return entries;
        }

        try (BufferedReader reader = Files.newBufferedReader(walFilePath, StandardCharsets.UTF_8)) {
            String line;
            long maxSeq = 0;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                Map<String, Object> raw = mapper.readValue(line, Map.class);
                String type = (String) raw.get("type");
                long seq = ((Number) raw.get("seq")).longValue();
                maxSeq = Math.max(maxSeq, seq);
                Map<String, Object> payload = (Map<String, Object>) raw.get("payload");

                if ("ORDER".equals(type)) {
                    Order order = new Order(
                            (String) payload.get("id"),
                            (String) payload.get("symbol"),
                            Side.valueOf((String) payload.get("side")),
                            OrderType.valueOf((String) payload.get("orderType")),
                            new BigDecimal((String) payload.get("price")),
                            new BigDecimal((String) payload.get("quantity")),
                            Instant.parse((String) payload.get("timestamp"))
                    );
                    entries.add(new WalEntry(seq, WalEntryType.ORDER, order, null));
                } else if ("TRADE".equals(type)) {
                    Trade trade = new Trade(
                            (String) payload.get("tradeId"),
                            (String) payload.get("buyOrderId"),
                            (String) payload.get("sellOrderId"),
                            (String) payload.get("symbol"),
                            new BigDecimal((String) payload.get("price")),
                            new BigDecimal((String) payload.get("quantity")),
                            Instant.parse((String) payload.get("timestamp")),
                            ((Number) payload.get("sequenceId")).longValue()
                    );
                    entries.add(new WalEntry(seq, WalEntryType.TRADE, null, trade));
                }
            }
            // Reset sequence counter to continue after the last replayed entry
            sequenceCounter.set(maxSeq);
            log.info("WAL replay complete: {} entries, sequence reset to {}", entries.size(), maxSeq);
        } catch (IOException e) {
            log.error("WAL replay failed", e);
            throw new UncheckedIOException("WAL replay failure", e);
        }
        return entries;
    }

    /**
     * Returns the next sequence number (useful for trade construction).
     */
    public long nextSequence() {
        return sequenceCounter.incrementAndGet();
    }

    /**
     * Returns the current (last-written) sequence number.
     */
    public long currentSequence() {
        return sequenceCounter.get();
    }

    // ── WAL Entry Types ──────────────────────────────────────────────

    public enum WalEntryType { ORDER, TRADE }

    /**
     * Typed WAL entry returned during replay.
     */
    public record WalEntry(long sequence, WalEntryType type, Order order, Trade trade) {}
}
