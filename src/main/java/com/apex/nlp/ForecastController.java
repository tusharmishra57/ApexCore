package com.apex.nlp;

import com.apex.api.OrderRequest;
import com.apex.api.OrderResponse;
import com.apex.engine.MatchingEngine;
import com.apex.model.Order;
import com.apex.model.OrderType;
import com.apex.model.Side;
import com.apex.risk.AiTradingGuardrailService;
import com.apex.risk.PreTradeRiskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

/**
 * Controller exposing NLP forecasting endpoints and AI-driven automated order routing
 * protected by institutional-grade safety guardrails.
 */
@RestController
@RequestMapping("/api/forecast")
@CrossOrigin(origins = "*")
public class ForecastController {

    private static final Logger log = LoggerFactory.getLogger(ForecastController.class);

    private final NlpInferenceClient nlpClient;
    private final MatchingEngine matchingEngine;
    private final AiTradingGuardrailService aiGuardrailService;
    private final PreTradeRiskService preTradeRiskService;

    public ForecastController(
            NlpInferenceClient nlpClient,
            MatchingEngine matchingEngine,
            AiTradingGuardrailService aiGuardrailService,
            PreTradeRiskService preTradeRiskService
    ) {
        this.nlpClient = nlpClient;
        this.matchingEngine = matchingEngine;
        this.aiGuardrailService = aiGuardrailService;
        this.preTradeRiskService = preTradeRiskService;
    }

    /**
     * Check if Python inference microservice is online and model is loaded.
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> getHealth() {
        boolean healthy = nlpClient.isHealthy();
        return ResponseEntity.ok(Map.of(
                "nlpServiceHealthy", healthy,
                "timestamp", java.time.Instant.now().toString()
        ));
    }

    /**
     * Queries XGBoost + VADER inference server for price prediction & trade signal.
     */
    @PostMapping("/predict")
    public ResponseEntity<?> predict(@RequestBody ForecastRequest request) {
        Optional<ForecastResponse> forecast = nlpClient.getForecast(request);
        if (forecast.isEmpty()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "NLP inference service unreachable or failed to score"));
        }
        return ResponseEntity.ok(forecast.get());
    }

    /**
     * Automated AI Execution with Multi-Layered Guardrails:
     * 1. Obtains forecast from the NLP pipeline.
     * 2. Evaluates AI Model Guardrails (confidence gating, headline staleness, daily exposure cap, volatility sizing).
     * 3. Evaluates Pre-Trade Risk Guardrails (kill switches, circuit breakers, rate limits, fat-finger checks).
     * 4. Submits order to the in-memory matching engine and records in ledger.
     */
    @PostMapping("/auto-trade")
    public ResponseEntity<?> autoTrade(
            @RequestBody ForecastRequest request,
            @RequestParam(defaultValue = "10.0") BigDecimal quantity
    ) {
        // 1. Fetch AI Forecast from NLP service
        Optional<ForecastResponse> forecastOpt = nlpClient.getForecast(request);
        if (forecastOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "NLP inference service unreachable"));
        }
        ForecastResponse forecast = forecastOpt.get();

        // 2. Resolve current reference price
        BigDecimal currentPrice = matchingEngine.getReferencePrice(request.ticker());
        if (currentPrice == null && request.bars() != null && !request.bars().isEmpty()) {
            currentPrice = BigDecimal.valueOf(request.bars().get(request.bars().size() - 1).close());
        }
        if (currentPrice == null) {
            currentPrice = BigDecimal.valueOf(forecast.prediction());
        }

        // 3. AI Model Guardrails Check
        AiTradingGuardrailService.AiGuardrailResult aiCheck =
                aiGuardrailService.evaluateSignal(request, forecast, quantity, currentPrice);

        if (!aiCheck.approved()) {
            return ResponseEntity.ok(Map.of(
                    "actionTaken", "BLOCKED_BY_AI_GUARDRAIL",
                    "reason", aiCheck.rejectionReason(),
                    "forecast", forecast
            ));
        }

        // 4. Pre-Trade Risk Engine Validation
        Side side = forecast.isBuy() ? Side.BUY : Side.SELL;
        BigDecimal execQuantity = aiCheck.recommendedQuantity();

        OrderRequest orderReq = new OrderRequest(
                request.ticker().toUpperCase(),
                side,
                OrderType.MARKET,
                null,
                execQuantity,
                "AI_TRADER"
        );

        // This throws RiskViolationException if kill switch, circuit breaker, or fat-finger trips
        preTradeRiskService.validateOrder(orderReq, currentPrice, "AI_TRADER");

        // 5. Submit Order to In-Memory Engine
        Order order = new Order(
                request.ticker().toUpperCase(),
                side,
                OrderType.MARKET,
                new BigDecimal("999999999.99999999"), // Market order execution price
                execQuantity,
                "AI_TRADER"
        );

        Order submitted = matchingEngine.submitOrder(order);
        log.info("AI Signal Auto-Trade EXECUTED under guardrails: side={}, qty={}, ticker={}, orderId={}",
                side, execQuantity, request.ticker(), submitted.getId());

        OrderResponse orderResponse = new OrderResponse(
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

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of(
                "actionTaken", "ORDER_SUBMITTED",
                "guardrailStatus", "ALL_CHECKS_PASSED",
                "notionalValue", aiCheck.estimatedNotional(),
                "forecast", forecast,
                "order", orderResponse
        ));
    }
}
