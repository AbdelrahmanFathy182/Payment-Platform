package com.abdelrahman.orchestrator.dto;

import com.abdelrahman.orchestrator.domain.PaymentCurrency;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CreatePaymentRequest(
        @Positive long amount,
        @NotNull PaymentCurrency currency,
        @NotBlank String payer,
        @NotBlank String merchant) {
}
