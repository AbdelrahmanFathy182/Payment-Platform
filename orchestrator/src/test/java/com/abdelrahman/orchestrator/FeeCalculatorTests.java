package com.abdelrahman.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.abdelrahman.orchestrator.config.OrchestratorProperties;
import com.abdelrahman.orchestrator.domain.FeeBreakdown;
import com.abdelrahman.orchestrator.domain.FeeCalculator;
import com.abdelrahman.orchestrator.domain.PaymentCurrency;

class FeeCalculatorTests {

    private final FeeCalculator calculator = new FeeCalculator();

    private final OrchestratorProperties.Fee fee = new OrchestratorProperties.Fee(
            new BigDecimal("0.02"),
            RoundingMode.HALF_UP,
            java.util.Map.of(
                    PaymentCurrency.EGP, UUID.randomUUID(),
                    PaymentCurrency.USD, UUID.randomUUID()));

    @Test
    void calculatesTwoPercentPaidByMerchant() {
        assertEquals(new FeeBreakdown(300L, 14700L), calculator.calculate(15000L, fee));
    }

    @Test
    void roundsHalfUpToWholeMinorUnits() {
        assertEquals(new FeeBreakdown(3L, 122L), calculator.calculate(125L, fee));
        assertEquals(new FeeBreakdown(2L, 99L), calculator.calculate(101L, fee));
    }

    @Test
    void rejectsNonPositiveAmount() {
        assertThrows(IllegalArgumentException.class, () -> calculator.calculate(0L, fee));
    }
}
