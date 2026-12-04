package com.abdelrahman.orchestrator.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Deterministic PSP idempotency key for one payment attempt step.
 *
 * <p>Format: {@code {paymentId}:{attemptNo}:{AUTHORIZE|CAPTURE|VOID}}. The same
 * call is resent with the same key; a new attempt means a new key.
 */
public final class PspKey {

    private final UUID paymentId;
    private final int attemptNo;
    private final StepName step;
    private final String value;

    private PspKey(UUID paymentId, int attemptNo, StepName step) {
        if (paymentId == null) {
            throw new IllegalArgumentException("Payment id is required");
        }
        if (attemptNo < 1) {
            throw new IllegalArgumentException("Attempt number must be positive");
        }
        if (step == null) {
            throw new IllegalArgumentException("Step is required");
        }
        if (!isPspStep(step)) {
            throw new IllegalArgumentException("PSP key is not defined for step " + step);
        }

        this.paymentId = paymentId;
        this.attemptNo = attemptNo;
        this.step = step;
        this.value = paymentId + ":" + attemptNo + ":" + step.name();
    }

    public static PspKey of(UUID paymentId, int attemptNo, StepName step) {
        return new PspKey(paymentId, attemptNo, step);
    }

    public static PspKey authorize(UUID paymentId, int attemptNo) {
        return of(paymentId, attemptNo, StepName.AUTHORIZE);
    }

    public static PspKey capture(UUID paymentId, int attemptNo) {
        return of(paymentId, attemptNo, StepName.CAPTURE);
    }

    public static PspKey voidPayment(UUID paymentId, int attemptNo) {
        return of(paymentId, attemptNo, StepName.VOID);
    }

    public static boolean isPspStep(StepName step) {
        return step == StepName.AUTHORIZE || step == StepName.CAPTURE || step == StepName.VOID;
    }

    public UUID paymentId() {
        return paymentId;
    }

    public int attemptNo() {
        return attemptNo;
    }

    public StepName step() {
        return step;
    }

    public String value() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof PspKey that)) {
            return false;
        }
        return attemptNo == that.attemptNo
                && Objects.equals(paymentId, that.paymentId)
                && step == that.step;
    }

    @Override
    public int hashCode() {
        return Objects.hash(paymentId, attemptNo, step);
    }
}
