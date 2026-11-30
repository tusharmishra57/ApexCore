package com.apex.risk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Emergency Kill Switch Service.
 * Provides instant global or instrument-specific shutdown of order ingestion and matching.
 */
@Service
public class KillSwitchService {

    private static final Logger log = LoggerFactory.getLogger(KillSwitchService.class);

    private final AtomicBoolean globalKillSwitchActive = new AtomicBoolean(false);
    private volatile String globalKillReason = null;
    private volatile Instant globalKillTimestamp = null;

    private final ConcurrentHashMap<String, KillSwitchRecord> symbolKillSwitches = new ConcurrentHashMap<>();

    public record KillSwitchRecord(String symbol, String reason, Instant activatedAt) {}

    /**
     * Checks if trading is blocked either globally or for a specific instrument.
     */
    public boolean isBlocked(String symbol) {
        if (globalKillSwitchActive.get()) {
            return true;
        }
        if (symbol != null) {
            return symbolKillSwitches.containsKey(symbol.toUpperCase());
        }
        return false;
    }

    /**
     * Gets details about why trading is blocked.
     */
    public String getBlockReason(String symbol) {
        if (globalKillSwitchActive.get()) {
            return "GLOBAL KILL SWITCH ACTIVE: " + globalKillReason + " (since " + globalKillTimestamp + ")";
        }
        if (symbol != null) {
            KillSwitchRecord record = symbolKillSwitches.get(symbol.toUpperCase());
            if (record != null) {
                return "SYMBOL KILL SWITCH ACTIVE FOR " + symbol.toUpperCase() + ": " + record.reason() + " (since " + record.activatedAt() + ")";
            }
        }
        return null;
    }

    /**
     * Activate the global kill switch (stops all trading system-wide).
     */
    public void activateGlobal(String reason) {
        globalKillSwitchActive.set(true);
        globalKillReason = reason;
        globalKillTimestamp = Instant.now();
        log.warn("🚨 EMERGENCY: GLOBAL KILL SWITCH ACTIVATED! Reason: {}", reason);
    }

    /**
     * Deactivate the global kill switch.
     */
    public void deactivateGlobal() {
        globalKillSwitchActive.set(false);
        String prevReason = globalKillReason;
        globalKillReason = null;
        globalKillTimestamp = null;
        log.info("✅ GLOBAL KILL SWITCH DEACTIVATED. System restored (was: {})", prevReason);
    }

    /**
     * Activate the kill switch for an individual symbol.
     */
    public void activateSymbol(String symbol, String reason) {
        String sym = symbol.toUpperCase();
        symbolKillSwitches.put(sym, new KillSwitchRecord(sym, reason, Instant.now()));
        log.warn("🚨 KILL SWITCH ACTIVATED for {}: {}", sym, reason);
    }

    /**
     * Deactivate the kill switch for an individual symbol.
     */
    public void deactivateSymbol(String symbol) {
        String sym = symbol.toUpperCase();
        KillSwitchRecord removed = symbolKillSwitches.remove(sym);
        if (removed != null) {
            log.info("✅ KILL SWITCH DEACTIVATED for {}. Instrument restored.", sym);
        }
    }

    public boolean isGlobalActive() {
        return globalKillSwitchActive.get();
    }

    public Map<String, KillSwitchRecord> getActiveSymbolKills() {
        return Map.copyOf(symbolKillSwitches);
    }
}
