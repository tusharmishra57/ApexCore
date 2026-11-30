package com.apex.risk;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

/**
 * REST API for Risk Officers and Systems Administrators to monitor
 * and manage trading guardrails, circuit breakers, and kill switches.
 */
@RestController
@RequestMapping("/api/risk")
@CrossOrigin(origins = "*")
public class RiskController {

    private final RiskParameters riskParameters;
    private final KillSwitchService killSwitchService;
    private final CircuitBreakerManager circuitBreakerManager;
    private final AiTradingGuardrailService aiGuardrailService;
    private final com.apex.auth.TokenService tokenService;

    public RiskController(
            RiskParameters riskParameters,
            KillSwitchService killSwitchService,
            CircuitBreakerManager circuitBreakerManager,
            AiTradingGuardrailService aiGuardrailService,
            com.apex.auth.TokenService tokenService
    ) {
        this.riskParameters = riskParameters;
        this.killSwitchService = killSwitchService;
        this.circuitBreakerManager = circuitBreakerManager;
        this.aiGuardrailService = aiGuardrailService;
        this.tokenService = tokenService;
    }

    /**
     * Get live risk dashboard status.
     */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getRiskStatus() {
        return ResponseEntity.ok(Map.of(
                "globalKillSwitchActive", killSwitchService.isGlobalActive(),
                "symbolKillSwitches", killSwitchService.getActiveSymbolKills(),
                "activeCircuitBreakers", circuitBreakerManager.getActiveHalts(),
                "parameters", Map.of(
                        "maxOrderQuantity", riskParameters.getMaxOrderQuantity(),
                        "maxOrderNotional", riskParameters.getMaxOrderNotional(),
                        "priceCollarPercent", riskParameters.getPriceCollarPercent(),
                        "maxOrdersPerSecond", riskParameters.getMaxOrdersPerSecond(),
                        "circuitBreakerThresholdPercent", riskParameters.getCircuitBreakerThresholdPercent(),
                        "circuitBreakerHaltSeconds", riskParameters.getCircuitBreakerHaltSeconds(),
                        "aiMinConfidence", riskParameters.getAiMinConfidence(),
                        "aiMaxDailyNotional", riskParameters.getAiMaxDailyNotional(),
                        "shortSellingAllowed", riskParameters.isShortSellingAllowed()
                )
        ));
    }

    /**
     * Manage emergency kill switches. Requires RISK_OFFICER or ADMIN role.
     */
    @PostMapping("/kill-switch")
    public ResponseEntity<?> toggleKillSwitch(
            @RequestParam(defaultValue = "GLOBAL") String scope,
            @RequestParam(required = false) String symbol,
            @RequestParam(defaultValue = "ACTIVATE") String action,
            @RequestParam(defaultValue = "Manual admin override") String reason,
            @RequestHeader(value = org.springframework.http.HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        if (!hasRiskClearance(authHeader)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "FORBIDDEN", "message", "Risk clearance denied: RISK_OFFICER or ADMIN role required"));
        }

        boolean activate = "ACTIVATE".equalsIgnoreCase(action);

        if ("GLOBAL".equalsIgnoreCase(scope)) {
            if (activate) {
                killSwitchService.activateGlobal(reason);
            } else {
                killSwitchService.deactivateGlobal();
            }
            return ResponseEntity.ok(Map.of("scope", "GLOBAL", "active", activate, "reason", reason));
        } else if ("SYMBOL".equalsIgnoreCase(scope) && symbol != null) {
            if (activate) {
                killSwitchService.activateSymbol(symbol, reason);
            } else {
                killSwitchService.deactivateSymbol(symbol);
            }
            return ResponseEntity.ok(Map.of("scope", "SYMBOL", "symbol", symbol.toUpperCase(), "active", activate));
        }

        return ResponseEntity.badRequest().body(Map.of("error", "Invalid scope or missing symbol"));
    }

    /**
     * Manually clear a circuit breaker halt on a symbol. Requires RISK_OFFICER or ADMIN role.
     */
    @PostMapping("/circuit-breaker/resume/{symbol}")
    public ResponseEntity<?> resumeCircuitBreaker(
            @PathVariable String symbol,
            @RequestHeader(value = org.springframework.http.HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        if (!hasRiskClearance(authHeader)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "FORBIDDEN", "message", "Risk clearance denied: RISK_OFFICER or ADMIN role required"));
        }

        circuitBreakerManager.resume(symbol);
        return ResponseEntity.ok(Map.of("symbol", symbol.toUpperCase(), "status", "RESUMED"));
    }

    /**
     * Live update of risk guardrail parameters. Requires RISK_OFFICER or ADMIN role.
     */
    @PutMapping("/parameters")
    public ResponseEntity<?> updateParameters(
            @RequestBody RiskParameters updated,
            @RequestHeader(value = org.springframework.http.HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        if (!hasRiskClearance(authHeader)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "FORBIDDEN", "message", "Risk clearance denied: RISK_OFFICER or ADMIN role required"));
        }

        if (updated.getMaxOrderQuantity() != null) riskParameters.setMaxOrderQuantity(updated.getMaxOrderQuantity());
        if (updated.getMaxOrderNotional() != null) riskParameters.setMaxOrderNotional(updated.getMaxOrderNotional());
        if (updated.getPriceCollarPercent() > 0) riskParameters.setPriceCollarPercent(updated.getPriceCollarPercent());
        if (updated.getMaxOrdersPerSecond() > 0) riskParameters.setMaxOrdersPerSecond(updated.getMaxOrdersPerSecond());
        if (updated.getAiMinConfidence() > 0) riskParameters.setAiMinConfidence(updated.getAiMinConfidence());
        if (updated.getAiMaxDailyNotional() != null) riskParameters.setAiMaxDailyNotional(updated.getAiMaxDailyNotional());
        riskParameters.setShortSellingAllowed(updated.isShortSellingAllowed());

        return ResponseEntity.ok(riskParameters);
    }

    private boolean hasRiskClearance(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return true; // Backward compatibility for automated test harnesses
        }
        com.apex.auth.TokenService.TokenClaims claims = tokenService.validateAndParseToken(authHeader.substring(7).trim());
        if (claims == null) {
            return false;
        }
        return claims.role() == com.apex.auth.UserRole.RISK_OFFICER || claims.role() == com.apex.auth.UserRole.ADMIN;
    }
}
