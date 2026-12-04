package com.abdelrahman.orchestrator.client.psp;

import java.util.UUID;

import com.abdelrahman.orchestrator.domain.PaymentCurrency;

/**
 * One classified PSP call. Fields that do not apply are {@code null}.
 *
 * @param classification what the orchestrator should do next
 * @param state           the PSP payment state, when the response carried one
 * @param pspPaymentId    the PSP's payment id, when the response carried one
 * @param amountMinor     the amount the PSP reported, when present
 * @param currency        the currency the PSP reported, when present
 * @param errorCode       a short machine-readable reason for non-success results
 * @param rawBody         the raw response body, for storage and diagnostics
 */
public record PspCallResult(
        PspClassification classification,
        PspState state,
        UUID pspPaymentId,
        Long amountMinor,
        PaymentCurrency currency,
        String errorCode,
        String rawBody) {

    public static PspCallResult confirmed(
            PspState state, UUID pspPaymentId, long amountMinor, PaymentCurrency currency, String rawBody) {
        return new PspCallResult(PspClassification.CONFIRMED, state, pspPaymentId, amountMinor, currency, null, rawBody);
    }

    public static PspCallResult declined(
            UUID pspPaymentId, long amountMinor, PaymentCurrency currency, String rawBody) {
        return new PspCallResult(
                PspClassification.DECLINED, PspState.DECLINED, pspPaymentId, amountMinor, currency, null, rawBody);
    }

    public static PspCallResult pending(
            UUID pspPaymentId, long amountMinor, PaymentCurrency currency, String rawBody) {
        return new PspCallResult(
                PspClassification.PENDING, PspState.PENDING, pspPaymentId, amountMinor, currency, null, rawBody);
    }

    public static PspCallResult transientFailure(String errorCode, String rawBody) {
        return new PspCallResult(PspClassification.TRANSIENT, null, null, null, null, errorCode, rawBody);
    }

    public static PspCallResult inDoubt(String errorCode, String rawBody) {
        return new PspCallResult(PspClassification.IN_DOUBT, null, null, null, null, errorCode, rawBody);
    }

    public static PspCallResult hardError(String errorCode, String rawBody) {
        return new PspCallResult(PspClassification.HARD_ERROR, null, null, null, null, errorCode, rawBody);
    }

    public static PspCallResult bug(String errorCode, String rawBody) {
        return new PspCallResult(PspClassification.BUG, null, null, null, null, errorCode, rawBody);
    }

    public boolean isConfirmed() {
        return classification == PspClassification.CONFIRMED;
    }

    public boolean isDeclined() {
        return classification == PspClassification.DECLINED;
    }

    public boolean isPending() {
        return classification == PspClassification.PENDING;
    }

    public boolean isInDoubt() {
        return classification == PspClassification.IN_DOUBT;
    }
}
