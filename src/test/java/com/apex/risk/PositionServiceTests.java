package com.apex.risk;

import com.apex.model.Trade;
import com.apex.model.TradeExecutedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PositionServiceTests {

    private PositionService positionService;

    @BeforeEach
    void setUp() {
        positionService = new PositionService();
    }

    @Test
    @DisplayName("Verify default demo inventory seeding")
    void testInitialInventorySeeding() {
        assertEquals(new BigDecimal("100"), positionService.getHeldPosition("trader1", "AAPL"));
        assertEquals(new BigDecimal("50"), positionService.getHeldPosition("trader1", "TSLA"));
        assertEquals(new BigDecimal("200"), positionService.getHeldPosition("trader1", "NVDA"));
        assertEquals(new BigDecimal("75"), positionService.getHeldPosition("trader1", "MSFT"));

        assertEquals(new BigDecimal("100"), positionService.getAvailablePosition("trader1", "AAPL"));
        assertEquals(BigDecimal.ZERO, positionService.getReservedSell("trader1", "AAPL"));
    }

    @Test
    @DisplayName("Reservation reduces available position while preserving held position")
    void testReserveSellReducesAvailable() {
        positionService.reserveSell("ord-1", "trader1", "AAPL", new BigDecimal("40"));

        assertEquals(new BigDecimal("100"), positionService.getHeldPosition("trader1", "AAPL"));
        assertEquals(new BigDecimal("40"), positionService.getReservedSell("trader1", "AAPL"));
        assertEquals(new BigDecimal("60"), positionService.getAvailablePosition("trader1", "AAPL"));

        // Release reservation restores available
        positionService.releaseReservation("ord-1");
        assertEquals(BigDecimal.ZERO, positionService.getReservedSell("trader1", "AAPL"));
        assertEquals(new BigDecimal("100"), positionService.getAvailablePosition("trader1", "AAPL"));
    }

    @Test
    @DisplayName("TradeExecutedEvent settlement credits buyer and debits seller")
    void testTradeExecutedEventSettlement() {
        String buyOrderId = "b-100";
        String sellOrderId = "s-200";

        // Register order owners
        positionService.registerOrderTrader(buyOrderId, "trader1");
        positionService.registerOrderTrader(sellOrderId, "admin");

        // Admin sells 50 AAPL, reserves 50
        positionService.reserveSell(sellOrderId, "admin", "AAPL", new BigDecimal("50"));
        assertEquals(new BigDecimal("50"), positionService.getReservedSell("admin", "AAPL"));

        BigDecimal buyerInitial = positionService.getHeldPosition("trader1", "AAPL"); // 100
        BigDecimal sellerInitial = positionService.getHeldPosition("admin", "AAPL");   // 500

        Trade trade = new Trade(
                "t-999",
                buyOrderId,
                sellOrderId,
                "AAPL",
                new BigDecimal("150.00"),
                new BigDecimal("50"),
                Instant.now(),
                101L
        );

        positionService.handleTradeExecutedEvent(new TradeExecutedEvent(trade));

        // Buyer credited +50 (100 -> 150)
        assertEquals(buyerInitial.add(new BigDecimal("50")), positionService.getHeldPosition("trader1", "AAPL"));

        // Seller debited -50 (500 -> 450) and reservation released (50 -> 0)
        assertEquals(sellerInitial.subtract(new BigDecimal("50")), positionService.getHeldPosition("admin", "AAPL"));
        assertEquals(BigDecimal.ZERO, positionService.getReservedSell("admin", "AAPL"));
    }

    @Test
    @DisplayName("PositionDto maps accurately across held, reserved, and available")
    void testPositionDtoIntegrity() {
        positionService.setHeldPosition("trader1", "AMZN", new BigDecimal("80"));
        positionService.reserveSell("ord-amzn", "trader1", "AMZN", new BigDecimal("30"));

        PositionService.PositionDto dto = positionService.getPosition("trader1", "AMZN");
        assertEquals("AMZN", dto.symbol());
        assertEquals(new BigDecimal("80"), dto.heldQuantity());
        assertEquals(new BigDecimal("30"), dto.reservedQuantity());
        assertEquals(new BigDecimal("50"), dto.availableQuantity());

        Map<String, PositionService.PositionDto> all = positionService.getAllPositions("trader1");
        assertTrue(all.containsKey("AMZN"));
        assertEquals(new BigDecimal("50"), all.get("AMZN").availableQuantity());
    }
}
