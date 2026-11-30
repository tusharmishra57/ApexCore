package com.apex.api;

import com.apex.engine.MatchingEngine;
import com.apex.ledger.LedgerEntry;
import com.apex.ledger.LedgerService;
import com.apex.model.Order;
import com.apex.model.OrderType;
import com.apex.model.Trade;
import com.apex.risk.PreTradeRiskService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * REST API for the ApexCore Trading Engine.
 *
 * <h3>Endpoints</h3>
 * <pre>
 *   POST   /api/orders              Submit a new order (Risk Guardrails enforced)
 *   GET    /api/book/{symbol}       Order book depth snapshot
 *   GET    /api/trades/recent       Recent executed trades
 *   GET    /api/symbols             Active traded symbols
 *   GET    /api/ledger/trade/{id}   Ledger entries for a trade
 *   GET    /api/ledger/order/{id}   Ledger entries for an order
 *   GET    /api/health              Engine health check
 * </pre>
 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);

    private final MatchingEngine matchingEngine;
    private final LedgerService ledgerService;
    private final PreTradeRiskService preTradeRiskService;
    private final com.apex.auth.TokenService tokenService;
    private final com.apex.risk.PositionService positionService;

    public OrderController(
            MatchingEngine matchingEngine,
            LedgerService ledgerService,
            PreTradeRiskService preTradeRiskService,
            com.apex.auth.TokenService tokenService,
            com.apex.risk.PositionService positionService
    ) {
        this.matchingEngine = matchingEngine;
        this.ledgerService = ledgerService;
        this.preTradeRiskService = preTradeRiskService;
        this.tokenService = tokenService;
        this.positionService = positionService;
    }

    // ── Order Submission ─────────────────────────────────────────────

    /**
     * Submit a new order to the matching engine.
     *
     * <p>Flow: Validate Schema → Pre-Trade Risk Guardrails → Create Order → WAL append → Enqueue for matching → Return
     *
     * <p>Note: The response returns immediately with status NEW.
     * Actual matching happens asynchronously on the engine's virtual thread.
     * Fills are pushed via WebSocket to {@code /topic/trades}.
     */
    @PostMapping("/orders")
    public ResponseEntity<OrderResponse> submitOrder(
            @Valid @RequestBody OrderRequest request,
            @RequestHeader(value = org.springframework.http.HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        // Validate: LIMIT orders require a price
        if (request.orderType() == OrderType.LIMIT && request.price() == null) {
            return ResponseEntity.badRequest().build();
        }

        // 1. Resolve trader identity (JWT Token -> request param -> demo trader)
        String traderId = resolveTraderId(authHeader, request);

        // 2. Fetch current market reference price for price-collar validation
        BigDecimal referencePrice = matchingEngine.getReferencePrice(request.symbol());

        // 3. Pre-Trade Risk & Safety Guardrails Evaluation (including Inventory / Short-Selling Guardrail)
        preTradeRiskService.validateOrder(request, referencePrice, traderId);

        // For MARKET orders, use MAX_VALUE as price (will match at best available)
        BigDecimal effectivePrice = request.orderType() == OrderType.MARKET
                ? new BigDecimal("999999999.99999999")
                : request.price();

        Order order = new Order(
                request.symbol().toUpperCase(),
                request.side(),
                request.orderType(),
                effectivePrice,
                request.quantity(),
                traderId
        );

        // 4. Reserve inventory for SELL orders prior to submission to block simultaneous over-selling
        if (request.side() == com.apex.model.Side.SELL) {
            positionService.reserveSell(order.getId(), traderId, request.symbol(), request.quantity());
        }
        positionService.registerOrderTrader(order.getId(), traderId);

        Order submitted;
        try {
            submitted = matchingEngine.submitOrder(order);
        } catch (Exception e) {
            if (request.side() == com.apex.model.Side.SELL) {
                positionService.releaseReservation(order.getId());
            }
            throw e;
        }

        OrderResponse response = new OrderResponse(
                submitted.getId(),
                submitted.getSymbol(),
                submitted.getSide(),
                submitted.getOrderType(),
                submitted.getPrice(),
                submitted.getOriginalQuantity(),
                submitted.getRemainingQuantity(),
                submitted.getStatus(),
                submitted.getTimestamp()
        );

        log.info("Order submitted via REST by [{}]: {}", traderId, submitted);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    private String resolveTraderId(String authHeader, OrderRequest request) {
        if (request != null && request.traderId() != null && !request.traderId().isBlank()) {
            return request.traderId().trim();
        }
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            com.apex.auth.TokenService.TokenClaims claims = tokenService.validateAndParseToken(authHeader.substring(7).trim());
            if (claims != null && claims.username() != null && !claims.username().isBlank()) {
                return claims.username().trim();
            }
        }
        return "trader1"; // Default demo active trader
    }

    // ── Order Book ───────────────────────────────────────────────────

    /**
     * Returns the order book depth for a symbol (top 20 levels by default).
     */
    @GetMapping("/book/{symbol}")
    public ResponseEntity<Map<String, Object>> getOrderBook(
            @PathVariable String symbol,
            @RequestParam(defaultValue = "20") int levels) {
        return ResponseEntity.ok(matchingEngine.getBookDepth(symbol.toUpperCase(), levels));
    }

    // ── Trades ───────────────────────────────────────────────────────

    /**
     * Returns the most recent executed trades.
     */
    @GetMapping("/trades/recent")
    public ResponseEntity<List<Trade>> getRecentTrades(
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(matchingEngine.getRecentTrades(Math.min(limit, 500)));
    }

    // ── Symbols ──────────────────────────────────────────────────────

    /**
     * Returns all symbols with active order books.
     */
    @GetMapping("/symbols")
    public ResponseEntity<Set<String>> getActiveSymbols() {
        return ResponseEntity.ok(matchingEngine.getActiveSymbols());
    }

    // ── Ledger Queries ───────────────────────────────────────────────

    /**
     * Returns all 4 double-entry ledger records for a given trade.
     */
    @GetMapping("/ledger/trade/{tradeId}")
    public ResponseEntity<List<LedgerEntry>> getLedgerByTrade(@PathVariable String tradeId) {
        List<LedgerEntry> entries = ledgerService.getEntriesForTrade(tradeId);
        return entries.isEmpty()
                ? ResponseEntity.notFound().build()
                : ResponseEntity.ok(entries);
    }

    /**
     * Returns all ledger entries associated with an order.
     */
    @GetMapping("/ledger/order/{orderId}")
    public ResponseEntity<List<LedgerEntry>> getLedgerByOrder(@PathVariable String orderId) {
        List<LedgerEntry> entries = ledgerService.getEntriesForOrder(orderId);
        return entries.isEmpty()
                ? ResponseEntity.notFound().build()
                : ResponseEntity.ok(entries);
    }

    // ── Trader Inventory & Positions ─────────────────────────────────

    /**
     * Returns all held and available positions for the authenticated trader.
     */
    @GetMapping("/positions")
    public ResponseEntity<Map<String, com.apex.risk.PositionService.PositionDto>> getPositions(
            @RequestHeader(value = org.springframework.http.HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(required = false) String traderId
    ) {
        String activeTrader = (traderId != null && !traderId.isBlank())
                ? traderId
                : resolveTraderId(authHeader, null);
        return ResponseEntity.ok(positionService.getAllPositions(activeTrader));
    }

    /**
     * Returns the position for a specific symbol for the authenticated trader.
     */
    @GetMapping("/positions/{symbol}")
    public ResponseEntity<com.apex.risk.PositionService.PositionDto> getPosition(
            @PathVariable String symbol,
            @RequestHeader(value = org.springframework.http.HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(required = false) String traderId
    ) {
        String activeTrader = (traderId != null && !traderId.isBlank())
                ? traderId
                : resolveTraderId(authHeader, null);
        return ResponseEntity.ok(positionService.getPosition(activeTrader, symbol));
    }

    // ── Health ───────────────────────────────────────────────────────

    /**
     * Engine health check with live statistics.
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "engine", "ApexCore Matching Engine v0.1",
                "activeSymbols", matchingEngine.getActiveSymbols().size(),
                "recentTradesBuffered", matchingEngine.getRecentTrades(500).size(),
                "virtualThreads", Thread.activeCount(),
                "timestamp", java.time.Instant.now().toString()
        ));
    }
}
