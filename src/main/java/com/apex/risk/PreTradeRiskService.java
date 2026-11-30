package com.apex.risk;

import com.apex.api.OrderRequest;
import com.apex.model.OrderType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Pre-Trade Risk Engine.
 * Evaluates every incoming order against all market, system, and account safety guardrails
 * prior to submission into the in-memory matching engine.
 */
@Service
public class PreTradeRiskService {

    private static final Logger log = LoggerFactory.getLogger(PreTradeRiskService.class);

    private final RiskParameters riskParameters;
    private final KillSwitchService killSwitchService;
    private final CircuitBreakerManager circuitBreakerManager;
    private final OrderRateLimiter orderRateLimiter;
    private final PositionService positionService;

    public PreTradeRiskService(
            RiskParameters riskParameters,
            KillSwitchService killSwitchService,
            CircuitBreakerManager circuitBreakerManager,
            OrderRateLimiter orderRateLimiter
    ) {
        this(riskParameters, killSwitchService, circuitBreakerManager, orderRateLimiter, new PositionService());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PreTradeRiskService(
            RiskParameters riskParameters,
            KillSwitchService killSwitchService,
            CircuitBreakerManager circuitBreakerManager,
            OrderRateLimiter orderRateLimiter,
            PositionService positionService
    ) {
        this.riskParameters = riskParameters;
        this.killSwitchService = killSwitchService;
        this.circuitBreakerManager = circuitBreakerManager;
        this.orderRateLimiter = orderRateLimiter;
        this.positionService = positionService;
    }

    public PositionService getPositionService() {
        return positionService;
    }

    /**
     * Validates an order against all active pre-trade risk guardrails using default trader attribution.
     *
     * @param request        The inbound order request
     * @param referencePrice Current market reference price (best mid or last trade; can be null if book is empty)
     * @throws RiskViolationException if any guardrail is violated
     */
    public void validateOrder(OrderRequest request, BigDecimal referencePrice) {
        String traderId = request.traderId() != null ? request.traderId() : "DEFAULT_TRADER";
        validateOrder(request, referencePrice, traderId);
    }

    /**
     * Validates an order against all active pre-trade risk guardrails with explicit trader attribution.
     *
     * @param request        The inbound order request
     * @param referencePrice Current market reference price
     * @param traderId       Identifier of the trader submitting the order
     * @throws RiskViolationException if any guardrail is violated
     */
    public void validateOrder(OrderRequest request, BigDecimal referencePrice, String traderId) {
        String symbol = request.symbol().toUpperCase();

        // 1. Emergency Kill Switch Check
        if (killSwitchService.isBlocked(symbol)) {
            String reason = killSwitchService.getBlockReason(symbol);
            throw new RiskViolationException(RiskViolationType.KILL_SWITCH_ACTIVE, symbol, reason);
        }

        // 2. Volatility Circuit Breaker Check
        if (circuitBreakerManager.isHalted(symbol)) {
            var halt = circuitBreakerManager.getHaltRecord(symbol);
            String reason = halt.map(CircuitBreakerManager.HaltRecord::reason)
                    .orElse("Trading temporarily halted by circuit breaker");
            throw new RiskViolationException(RiskViolationType.CIRCUIT_BREAKER_HALTED, symbol, reason);
        }

        // 3. High-Frequency Rate Throttling Check
        if (!orderRateLimiter.checkRate(symbol)) {
            String msg = String.format("Order submission rate throttled for %s: exceeds %d orders/sec limit",
                    symbol, riskParameters.getMaxOrdersPerSecond());
            throw new RiskViolationException(RiskViolationType.ORDER_RATE_LIMIT_EXCEEDED, symbol, msg);
        }

        // 4. Fat-Finger Maximum Quantity Guardrail
        BigDecimal qty = request.quantity();
        if (qty != null && qty.compareTo(riskParameters.getMaxOrderQuantity()) > 0) {
            String msg = String.format("Order quantity (%s) exceeds maximum allowed limit (%s) for %s",
                    qty, riskParameters.getMaxOrderQuantity(), symbol);
            throw new RiskViolationException(RiskViolationType.FAT_FINGER_MAX_QUANTITY, symbol, msg);
        }

        // 5. Fat-Finger Maximum Notional Value Guardrail
        BigDecimal effectivePrice = request.orderType() == OrderType.LIMIT ? request.price() : referencePrice;
        if (effectivePrice != null && qty != null) {
            BigDecimal notional = effectivePrice.multiply(qty);
            if (notional.compareTo(riskParameters.getMaxOrderNotional()) > 0) {
                String msg = String.format("Order notional value ($%s) exceeds maximum allowed dollar limit ($%s) for %s",
                        notional.setScale(2, RoundingMode.HALF_UP),
                        riskParameters.getMaxOrderNotional().setScale(2, RoundingMode.HALF_UP),
                        symbol);
                throw new RiskViolationException(RiskViolationType.FAT_FINGER_MAX_NOTIONAL, symbol, msg);
            }
        }

        // 6. Price Collar / Price Banding Guardrail (for LIMIT orders when a reference price exists)
        if (request.orderType() == OrderType.LIMIT && request.price() != null && referencePrice != null
                && referencePrice.compareTo(BigDecimal.ZERO) > 0) {
            double collarPercent = riskParameters.getPriceCollarPercent();
            BigDecimal collarDelta = referencePrice.multiply(BigDecimal.valueOf(collarPercent));
            BigDecimal lowerCollar = referencePrice.subtract(collarDelta);
            BigDecimal upperCollar = referencePrice.add(collarDelta);

            if (request.price().compareTo(lowerCollar) < 0 || request.price().compareTo(upperCollar) > 0) {
                String msg = String.format("Limit price (%s) is outside allowable collar [%s - %s] (±%.1f%% of market reference %s) for %s",
                        request.price(),
                        lowerCollar.setScale(4, RoundingMode.HALF_UP),
                        upperCollar.setScale(4, RoundingMode.HALF_UP),
                        collarPercent * 100,
                        referencePrice,
                        symbol);
                throw new RiskViolationException(RiskViolationType.PRICE_BAND_EXCEEDED, symbol, msg);
            }
        }

        // 7. Inventory & Short-Selling Guardrail (Naked Shorting Prohibition)
        if (request.side() == com.apex.model.Side.SELL && !riskParameters.isShortSellingAllowed()) {
            String activeTrader = (traderId != null && !traderId.isBlank()) ? traderId : "DEFAULT_TRADER";
            BigDecimal available = positionService.getAvailablePosition(activeTrader, symbol);

            if (available.compareTo(BigDecimal.ZERO) <= 0) {
                String msg = String.format("Trader '%s' holds 0 available shares of %s (held: %s, reserved: %s). Short selling is prohibited.",
                        activeTrader, symbol,
                        positionService.getHeldPosition(activeTrader, symbol),
                        positionService.getReservedSell(activeTrader, symbol));
                throw new RiskViolationException(RiskViolationType.INSUFFICIENT_POSITION, symbol, msg);
            }

            if (qty != null && qty.compareTo(available) > 0) {
                String msg = String.format("SELL quantity (%s) exceeds available position (%s shares) for trader '%s' in %s (held: %s, reserved: %s). Short selling is prohibited.",
                        qty, available, activeTrader, symbol,
                        positionService.getHeldPosition(activeTrader, symbol),
                        positionService.getReservedSell(activeTrader, symbol));
                throw new RiskViolationException(RiskViolationType.INSUFFICIENT_POSITION, symbol, msg);
            }
        }

        log.debug("Pre-trade risk checks passed for trader [{}] {} {} {} @ {}",
                traderId, request.side(), qty, symbol, request.price());
    }
}
