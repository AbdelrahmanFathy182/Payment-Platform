package com.abdelrahman.orchestrator.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "payment_steps")
public class PaymentStep {

    @Id
    private UUID id;

    @Column(name = "payment_id", nullable = false)
    private UUID paymentId;

    @Column(name = "attempt_no", nullable = false)
    private int attemptNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "step", nullable = false)
    private StepName step;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private StepStatus status;

    @Column(name = "psp_key")
    private String pspKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_payload", nullable = false)
    private String requestPayload;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_payload")
    private String responsePayload;

    @Column(name = "started_at", nullable = false, insertable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "next_poll_at")
    private Instant nextPollAt;

    @Column(name = "poll_count", nullable = false)
    private int pollCount;

    @Column(name = "capture_alert_at")
    private Instant captureAlertAt;

    @Column(name = "step_alert_at")
    private Instant stepAlertAt;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    protected PaymentStep() {
    }

    private PaymentStep(
            UUID id,
            UUID paymentId,
            int attemptNo,
            StepName step,
            String pspKey,
            String requestPayload,
            Instant captureAlertAt,
            Instant stepAlertAt) {
        if (id == null) {
            throw new IllegalArgumentException("Step id is required");
        }
        if (paymentId == null) {
            throw new IllegalArgumentException("Payment id is required");
        }
        if (attemptNo < 1) {
            throw new IllegalArgumentException("Attempt number must be positive");
        }
        if (step == null) {
            throw new IllegalArgumentException("Step name is required");
        }
        if (requestPayload == null || requestPayload.isBlank()) {
            throw new IllegalArgumentException("Request payload is required");
        }

        this.id = id;
        this.paymentId = paymentId;
        this.attemptNo = attemptNo;
        this.step = step;
        this.pspKey = pspKey;
        this.requestPayload = requestPayload;
        this.status = StepStatus.IN_FLIGHT;
        this.pollCount = 0;
        this.captureAlertAt = captureAlertAt;
        this.stepAlertAt = stepAlertAt;
    }

    public static PaymentStep authorize(
            UUID id,
            UUID paymentId,
            int attemptNo,
            String pspKey,
            String requestPayload,
            Instant stepAlertAt) {
        requireKey(pspKey);
        return new PaymentStep(
                id, paymentId, attemptNo, StepName.AUTHORIZE, pspKey, requestPayload, null, stepAlertAt);
    }

    public static PaymentStep capture(
            UUID id,
            UUID paymentId,
            int attemptNo,
            String pspKey,
            String requestPayload,
            Instant captureAlertAt) {
        requireKey(pspKey);
        return new PaymentStep(
                id, paymentId, attemptNo, StepName.CAPTURE, pspKey, requestPayload, captureAlertAt, null);
    }

    public static PaymentStep voidPayment(
            UUID id,
            UUID paymentId,
            int attemptNo,
            String pspKey,
            String requestPayload,
            Instant stepAlertAt) {
        requireKey(pspKey);
        return new PaymentStep(
                id, paymentId, attemptNo, StepName.VOID, pspKey, requestPayload, null, stepAlertAt);
    }

    public static PaymentStep ledgerPost(
            UUID id,
            UUID paymentId,
            int attemptNo,
            String requestPayload) {
        return new PaymentStep(
                id, paymentId, attemptNo, StepName.LEDGER_POST, null, requestPayload, null, null);
    }

    /** Move from in flight to in doubt. Polling starts from {@code nextPollAt}. */
    public void markInDoubt(String responsePayload, Instant nextPollAt) {
        requireStatus(StepStatus.IN_FLIGHT, "mark in doubt");
        requirePollTime(nextPollAt);
        this.status = StepStatus.IN_DUBT;
        this.responsePayload = responsePayload;
        this.nextPollAt = nextPollAt;
    }

    /** Record one query of the same PSP key and schedule the next poll. */
    public void recordPoll(String responsePayload, Instant nextPollAt) {
        requireStatus(StepStatus.IN_DUBT, "record poll");
        requirePollTime(nextPollAt);
        this.pollCount++;
        this.responsePayload = responsePayload;
        this.nextPollAt = nextPollAt;
    }

    /** Resend the same PSP call with the same key; no new step row is created. */
    public void markInFlight() {
        requireStatus(StepStatus.IN_DUBT, "resend");
        this.status = StepStatus.IN_FLIGHT;
        this.nextPollAt = null;
    }

    public void markDone(String responsePayload) {
        requireStatuses("complete", StepStatus.IN_FLIGHT, StepStatus.IN_DUBT);
        this.status = StepStatus.DONE;
        this.responsePayload = responsePayload;
        this.nextPollAt = null;
        clearAlerts();
    }

    public void markFailed(String responsePayload) {
        requireStatuses("fail", StepStatus.IN_FLIGHT, StepStatus.IN_DUBT);
        this.status = StepStatus.FAILED;
        this.responsePayload = responsePayload;
        this.nextPollAt = null;
        clearAlerts();
    }

    public UUID id() {
        return id;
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

    public StepStatus status() {
        return status;
    }

    public String pspKey() {
        return pspKey;
    }

    public String requestPayload() {
        return requestPayload;
    }

    public String responsePayload() {
        return responsePayload;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant nextPollAt() {
        return nextPollAt;
    }

    public int pollCount() {
        return pollCount;
    }

    public Instant captureAlertAt() {
        return captureAlertAt;
    }

    public Instant stepAlertAt() {
        return stepAlertAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    private void clearAlerts() {
        this.captureAlertAt = null;
        this.stepAlertAt = null;
    }

    private void requireStatus(StepStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("Cannot " + action + " a step in status " + status);
        }
    }

    private void requireStatuses(String action, StepStatus... expected) {
        for (StepStatus candidate : expected) {
            if (status == candidate) {
                return;
            }
        }
        throw new IllegalStateException("Cannot " + action + " a step in status " + status);
    }

    private static void requireKey(String pspKey) {
        if (pspKey == null || pspKey.isBlank()) {
            throw new IllegalArgumentException("PSP key is required");
        }
        if (pspKey.length() > 255) {
            throw new IllegalArgumentException("PSP key must be at most 255 characters");
        }
    }

    private static void requirePollTime(Instant nextPollAt) {
        if (nextPollAt == null) {
            throw new IllegalArgumentException("Next poll time is required");
        }
    }
}
