package com.apex.risk;

import com.apex.api.OrderRequest;
import com.apex.model.OrderType;
import com.apex.model.Side;
import com.apex.nlp.ForecastRequest;
import com.apex.nlp.ForecastResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PreTradeRiskGuardrailTests {

    private RiskParameters parameters;
    private KillSwitchService killSwitchService;
    private CircuitBreakerManager circuitBreakerManager;
    private OrderRateLimiter rateLimiter;
    private PreTradeRiskService riskService;
    private AiTradingGuardrailService aiGuardrailService;

    @BeforeEach
    void setUp() {
        parameters = new RiskParameters();
        parameters.setMaxOrderQuantity(new BigDecimal("1000"));
        parameters.setMaxOrderNotional(new BigDecimal("50000.00"));
        parameters.setPriceCollarPercent(0.10); // ±10%
        parameters.setMaxOrdersPerSecond(5);

        killSwitchService = new KillSwitchService();
        circuitBreakerManager = new CircuitBreakerManager(parameters);
        rateLimiter = new OrderRateLimiter(parameters);
        riskService = new PreTradeRiskService(parameters, killSwitchService, circuitBreakerManager, rateLimiter);
        aiGuardrailService = new AiTradingGuardrailService(parameters);
    }

    @Test
    @DisplayName("Fat-Finger: Reject orders exceeding max quantity")
    void testFatFingerQuantityGuardrail() {
        OrderRequest request = new OrderRequest(
                "AAPL", Side.BUY, OrderType.LIMIT,
                new BigDecimal("150.00"),
                new BigDecimal("5000") // Exceeds 1000 max
        );

        RiskViolationException ex = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(request, new BigDecimal("150.00")));

        assertEquals(RiskViolationType.FAT_FINGER_MAX_QUANTITY, ex.getViolationType());
    }

    @Test
    @DisplayName("Fat-Finger: Reject orders exceeding max notional dollar value")
    void testFatFingerNotionalGuardrail() {
        OrderRequest request = new OrderRequest(
                "AAPL", Side.BUY, OrderType.LIMIT,
                new BigDecimal("200.00"),
                new BigDecimal("500") // 200 * 500 = $100,000 > $50,000 max
        );

        RiskViolationException ex = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(request, new BigDecimal("200.00")));

        assertEquals(RiskViolationType.FAT_FINGER_MAX_NOTIONAL, ex.getViolationType());
    }

    @Test
    @DisplayName("Price Collar: Reject limit prices deviating by >10% from market reference")
    void testPriceCollarExceeded() {
        BigDecimal referencePrice = new BigDecimal("100.00"); // Allowed band: [90.00 - 110.00]

        // Case 1: Too high (+20%)
        OrderRequest highOrder = new OrderRequest(
                "AAPL", Side.BUY, OrderType.LIMIT,
                new BigDecimal("120.00"),
                new BigDecimal("10")
        );
        RiskViolationException exHigh = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(highOrder, referencePrice));
        assertEquals(RiskViolationType.PRICE_BAND_EXCEEDED, exHigh.getViolationType());

        // Case 2: Too low (-20%)
        OrderRequest lowOrder = new OrderRequest(
                "AAPL", Side.BUY, OrderType.LIMIT,
                new BigDecimal("80.00"),
                new BigDecimal("10")
        );
        RiskViolationException exLow = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(lowOrder, referencePrice));
        assertEquals(RiskViolationType.PRICE_BAND_EXCEEDED, exLow.getViolationType());
    }

    @Test
    @DisplayName("Price Collar: Allow limit prices inside allowable band")
    void testPriceCollarWithinBand() {
        BigDecimal referencePrice = new BigDecimal("100.00");
        OrderRequest validOrder = new OrderRequest(
                "AAPL", Side.BUY, OrderType.LIMIT,
                new BigDecimal("105.00"), // +5% is within ±10%
                new BigDecimal("10")
        );

        assertDoesNotThrow(() -> riskService.validateOrder(validOrder, referencePrice));
    }

    @Test
    @DisplayName("Kill Switch: Instantly reject orders when emergency kill switch is active")
    void testEmergencyKillSwitchGuardrail() {
        killSwitchService.activateGlobal("Exchange-wide connectivity emergency");

        OrderRequest request = new OrderRequest(
                "AAPL", Side.BUY, OrderType.LIMIT,
                new BigDecimal("100.00"),
                new BigDecimal("10")
        );

        RiskViolationException ex = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(request, new BigDecimal("100.00")));

        assertEquals(RiskViolationType.KILL_SWITCH_ACTIVE, ex.getViolationType());
    }

    @Test
    @DisplayName("Circuit Breaker: Reject orders when symbol trading is halted")
    void testCircuitBreakerHaltGuardrail() {
        // Trigger rapid swing to trip circuit breaker: 100 -> 120 (20% move)
        com.apex.model.Trade trade1 = new com.apex.model.Trade(
                "t1", "b1", "s1", "TSLA", new BigDecimal("100.00"), new BigDecimal("10"), java.time.Instant.now(), 1L);
        com.apex.model.Trade trade2 = new com.apex.model.Trade(
                "t2", "b2", "s2", "TSLA", new BigDecimal("120.00"), new BigDecimal("10"), java.time.Instant.now(), 2L);

        circuitBreakerManager.recordTrade(trade1);
        circuitBreakerManager.recordTrade(trade2);

        assertTrue(circuitBreakerManager.isHalted("TSLA"));

        OrderRequest request = new OrderRequest(
                "TSLA", Side.BUY, OrderType.LIMIT,
                new BigDecimal("120.00"),
                new BigDecimal("5")
        );

        RiskViolationException ex = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(request, new BigDecimal("120.00")));

        assertEquals(RiskViolationType.CIRCUIT_BREAKER_HALTED, ex.getViolationType());
    }

    @Test
    @DisplayName("AI Guardrail: Block execution if model confidence is below safety floor")
    void testAiGuardrailConfidenceFloor() {
        ForecastRequest request = new ForecastRequest(
                "AAPL", List.of(), List.of("Apple releases quarterly earnings")
        );
        ForecastResponse lowConfidenceForecast = new ForecastResponse(
                "AAPL", 155.0, "BUY", 0.52, 0.45, java.time.Instant.now().toString()
        );

        var result = aiGuardrailService.evaluateSignal(
                request, lowConfidenceForecast, new BigDecimal("10"), new BigDecimal("150.00"));

        assertFalse(result.approved());
        assertTrue(result.rejectionReason().contains("below safety threshold"));
    }

    @Test
    @DisplayName("AI Guardrail: Block execution if headline data is missing or stale")
    void testAiGuardrailMissingHeadlines() {
        ForecastRequest emptyHeadlinesRequest = new ForecastRequest("AAPL", List.of(), List.of());
        ForecastResponse forecast = new ForecastResponse(
                "AAPL", 155.0, "BUY", 0.85, 0.45, java.time.Instant.now().toString()
        );

        var result = aiGuardrailService.evaluateSignal(
                emptyHeadlinesRequest, forecast, new BigDecimal("10"), new BigDecimal("150.00"));

        assertFalse(result.approved());
        assertTrue(result.rejectionReason().contains("headline count"));
    }

    @Test
    @DisplayName("Short-Selling Guardrail: Reject SELL orders when trader holds 0 shares")
    void testShortSellingProhibitedWhenZeroHeld() {
        // DEFAULT_TRADER has 0 GOOGL shares
        OrderRequest sellRequest = new OrderRequest(
                "GOOGL", Side.SELL, OrderType.LIMIT,
                new BigDecimal("150.00"),
                new BigDecimal("10")
        );

        RiskViolationException ex = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(sellRequest, new BigDecimal("150.00"), "DEFAULT_TRADER"));

        assertEquals(RiskViolationType.INSUFFICIENT_POSITION, ex.getViolationType());
        assertTrue(ex.getMessage().contains("Short selling is prohibited"));
    }

    @Test
    @DisplayName("Short-Selling Guardrail: Reject SELL order when quantity exceeds held position")
    void testShortSellingProhibitedWhenExceedingHeldQuantity() {
        // DEFAULT_TRADER has 100 shares of AAPL
        OrderRequest sellRequest = new OrderRequest(
                "AAPL", Side.SELL, OrderType.LIMIT,
                new BigDecimal("150.00"),
                new BigDecimal("150") // Exceeds 100 held
        );

        RiskViolationException ex = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(sellRequest, new BigDecimal("150.00"), "DEFAULT_TRADER"));

        assertEquals(RiskViolationType.INSUFFICIENT_POSITION, ex.getViolationType());
        assertTrue(ex.getMessage().contains("exceeds available position"));
    }

    @Test
    @DisplayName("Short-Selling Guardrail: Allow SELL order within held position")
    void testSellOrderPermittedWithinHeldQuantity() {
        // DEFAULT_TRADER has 100 shares of AAPL
        OrderRequest sellRequest = new OrderRequest(
                "AAPL", Side.SELL, OrderType.LIMIT,
                new BigDecimal("150.00"),
                new BigDecimal("75") // 75 <= 100
        );

        assertDoesNotThrow(() ->
                riskService.validateOrder(sellRequest, new BigDecimal("150.00"), "DEFAULT_TRADER"));
    }

    @Test
    @DisplayName("Short-Selling Guardrail: Resting SELL reservation blocks subsequent over-selling")
    void testRestingSellOrderReservationPreventsOverSelling() {
        PositionService posService = riskService.getPositionService();
        posService.setHeldPosition("trader1", "AAPL", new BigDecimal("100"));

        // First order sells 60 shares
        OrderRequest firstSell = new OrderRequest(
                "AAPL", Side.SELL, OrderType.LIMIT,
                new BigDecimal("150.00"),
                new BigDecimal("60")
        );
        assertDoesNotThrow(() -> riskService.validateOrder(firstSell, new BigDecimal("150.00"), "trader1"));

        // Simulate reservation made by OrderController
        posService.reserveSell("ord-1", "trader1", "AAPL", new BigDecimal("60"));
        assertEquals(new BigDecimal("40"), posService.getAvailablePosition("trader1", "AAPL"));

        // Second order attempts to sell 50 shares (only 40 left available)
        OrderRequest secondSell = new OrderRequest(
                "AAPL", Side.SELL, OrderType.LIMIT,
                new BigDecimal("150.00"),
                new BigDecimal("50")
        );

        RiskViolationException ex = assertThrows(RiskViolationException.class, () ->
                riskService.validateOrder(secondSell, new BigDecimal("150.00"), "trader1"));

        assertEquals(RiskViolationType.INSUFFICIENT_POSITION, ex.getViolationType());
    }

    @Test
    @DisplayName("Short-Selling Guardrail: Allow short selling if explicitly enabled in parameters")
    void testShortSellingPermittedWhenParameterAllowed() {
        parameters.setShortSellingAllowed(true);

        OrderRequest shortSellRequest = new OrderRequest(
                "GOOGL", Side.SELL, OrderType.LIMIT,
                new BigDecimal("150.00"),
                new BigDecimal("50") // 0 held, but short selling allowed
        );

        assertDoesNotThrow(() ->
                riskService.validateOrder(shortSellRequest, new BigDecimal("150.00"), "DEFAULT_TRADER"));
    }
}
