package com.abdelrahman.orchestrator.client.psp;

import java.util.UUID;

import com.abdelrahman.orchestrator.domain.PaymentCurrency;

/**
 * Outbound PSP boundary. Implementations translate HTTP facts into
 * {@link PspCallResult}; they do not decide payment state.
 */
public interface PspClient {

    PspCallResult authorize(String idempotencyKey, long amountMinor, PaymentCurrency currency);

    PspCallResult capture(
            String idempotencyKey, UUID pspPaymentId, long amountMinor, PaymentCurrency currency);

    PspCallResult voidPayment(
            String idempotencyKey, UUID pspPaymentId, long amountMinor, PaymentCurrency currency);

    PspCallResult queryByKey(String idempotencyKey);
}
