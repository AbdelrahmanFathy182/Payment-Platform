package com.abdelrahman.orchestrator.domain;

import java.math.BigDecimal;

import org.springframework.stereotype.Component;

import com.abdelrahman.orchestrator.config.OrchestratorProperties;

@Component
public class FeeCalculator {

    public FeeBreakdown calculate(long amountMinor, OrchestratorProperties.Fee fee) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }

        long feeMinor = BigDecimal.valueOf(amountMinor)
                .multiply(fee.rate())
                .setScale(0, fee.rounding())
                .longValueExact();

        return new FeeBreakdown(feeMinor, amountMinor - feeMinor);
    }
}
