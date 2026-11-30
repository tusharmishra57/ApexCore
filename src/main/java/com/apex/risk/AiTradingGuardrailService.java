package com.apex.risk;

import com.apex.nlp.ForecastRequest;
import com.apex.nlp.ForecastResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Algorithmic & AI Model Risk Guardrail Service.
 * Protects capital from errant AI signals, data anomalies, model drift, and exposure limits.
 */
@Service
public class AiTradingGuardrailService {

    private static final Logger log = LoggerFactory.getLogger(AiTradingGuardrailService.class);

    private final RiskParameters riskParameters;

    /** Tracks daily cumulative AI trade volume: date -> symbol -> cumulative notional */
    private final AtomicReference<LocalDate> currentTradingDay = new AtomicReference<>(LocalDate.now());
    private final ConcurrentHashMap<String, BigDecimal> dailyNotionalSpent = new ConcurrentHashMap<>();

    public record AiGuardrailResult(
            boolean approved,
            String rejectionReason,
            BigDecimal recommendedQuantity,
            BigDecimal estimatedNotional
    ) {}

    public AiTradingGuardrailService(RiskParameters riskParameters) {
        this.riskParameters = riskParameters;
    }

    /**
     * Evaluates whether an automated AI trading signal is safe to execute.
     *
     * @param request       Inbound forecast request (OHLCV bars + news headlines)
     * @param forecast      Model prediction and signal
     * @param baseQuantity  Desired trade size
     * @param currentPrice  Current instrument price
     * @return Guardrail approval decision with calculated position sizing
     */
    public AiGuardrailResult evaluateSignal(
            ForecastRequest request,
            ForecastResponse forecast,
            BigDecimal baseQuantity,
            BigDecimal currentPrice
    ) {
        String symbol = request.ticker().toUpperCase();
        resetDailyCountersIfNewDay();

        // 1. Data Quality Guardrail: Minimum Headline Count
        if (request.headlines() == null || request.headlines().size() < riskParameters.getAiMinHeadlines()) {
            String msg = String.format("AI trade rejected: headline count (%d) below minimum requirement (%d)",
                    request.headlines() == null ? 0 : request.headlines().size(),
                    riskParameters.getAiMinHeadlines());
            log.warn(msg);
            return new AiGuardrailResult(false, msg, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        // 2. Minimum Confidence Gating
        if (forecast.confidence() < riskParameters.getAiMinConfidence()) {
            String msg = String.format("AI trade rejected: model confidence (%.2f) below safety threshold (%.2f)",
                    forecast.confidence(), riskParameters.getAiMinConfidence());
            log.warn(msg);
            return new AiGuardrailResult(false, msg, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        // 3. Signal Filter
        if (!forecast.isBuy() && !forecast.isSell()) {
            return new AiGuardrailResult(false, "Signal is HOLD or neutral", BigDecimal.ZERO, BigDecimal.ZERO);
        }

        // 4. Volatility-Adjusted Dynamic Position Sizing
        // Scale position proportional to confidence (0.65 to 1.0)
        double confidenceMultiplier = Math.min(1.0, Math.max(0.5, forecast.confidence()));
        BigDecimal adjustedQuantity = baseQuantity.multiply(BigDecimal.valueOf(confidenceMultiplier))
                .setScale(4, RoundingMode.HALF_UP);

        BigDecimal tradeNotional = adjustedQuantity.multiply(currentPrice).setScale(2, RoundingMode.HALF_UP);

        // 5. Cumulative Daily Exposure Cap
        BigDecimal currentDaySpent = dailyNotionalSpent.getOrDefault(symbol, BigDecimal.ZERO);
        BigDecimal newTotal = currentDaySpent.add(tradeNotional);

        if (newTotal.compareTo(riskParameters.getAiMaxDailyNotional()) > 0) {
            String msg = String.format("AI trade rejected: daily notional limit exceeded ($%s + $%s > $%s)",
                    currentDaySpent, tradeNotional, riskParameters.getAiMaxDailyNotional());
            log.warn(msg);
            return new AiGuardrailResult(false, msg, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        // Approve and reserve daily allocation
        dailyNotionalSpent.put(symbol, newTotal);
        log.info("AI Guardrail APPROVED for {}: qty={}, notional=${}, todayTotal=${}",
                symbol, adjustedQuantity, tradeNotional, newTotal);

        return new AiGuardrailResult(true, null, adjustedQuantity, tradeNotional);
    }

    private void resetDailyCountersIfNewDay() {
        LocalDate today = LocalDate.now();
        if (!today.equals(currentTradingDay.get())) {
            currentTradingDay.set(today);
            dailyNotionalSpent.clear();
            log.info("Daily AI trading exposure counters reset for {}", today);
        }
    }

    public BigDecimal getDailyNotionalSpent(String symbol) {
        return dailyNotionalSpent.getOrDefault(symbol.toUpperCase(), BigDecimal.ZERO);
    }
}
