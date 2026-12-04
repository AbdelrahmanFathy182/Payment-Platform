package com.abdelrahman.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.abdelrahman.orchestrator.domain.Attempt;
import com.abdelrahman.orchestrator.domain.AttemptId;
import com.abdelrahman.orchestrator.domain.AttemptStatus;
import com.abdelrahman.orchestrator.domain.PaymentStep;
import com.abdelrahman.orchestrator.domain.StepName;
import com.abdelrahman.orchestrator.domain.StepStatus;
import com.abdelrahman.orchestrator.repository.AttemptRepository;
import com.abdelrahman.orchestrator.repository.PaymentStepRepository;

class AttemptAndStepPersistenceTests extends OrchestratorDatabaseSetup {

    @Autowired
    private AttemptRepository attemptRepository;

    @Autowired
    private PaymentStepRepository stepRepository;

    @Test
    void attemptCanBeCreatedAndClosed() {
        UUID paymentId = insertPayment("attempt-close");

        Attempt attempt = Attempt.active(paymentId, 1);
        attemptRepository.saveAndFlush(attempt);

        Attempt stored = attemptRepository.findById(new AttemptId(paymentId, 1)).orElseThrow();
        assertEquals(AttemptStatus.ACTIVE, stored.status());
        assertTrue(stored.isActive());
        assertNull(stored.closedReason());
        assertNull(stored.closedAt());
        assertNotNull(stored.createdAt());

        Instant closedAt = Instant.parse("2026-12-04T10:15:30Z");
        stored.close("AUTHORIZE_DECLINED", closedAt);
        attemptRepository.saveAndFlush(stored);

        Attempt closed = attemptRepository.findById(new AttemptId(paymentId, 1)).orElseThrow();
        assertEquals(AttemptStatus.CLOSED, closed.status());
        assertFalse(closed.isActive());
        assertEquals("AUTHORIZE_DECLINED", closed.closedReason());
        assertEquals(closedAt, closed.closedAt());
    }

    @Test
    void paymentStepStoresPayloadsAndPollingState() {
        UUID paymentId = insertPayment("step-poll");
        attemptRepository.saveAndFlush(Attempt.active(paymentId, 1));

        UUID stepId = UUID.randomUUID();
        Instant alertAt = Instant.parse("2026-12-04T10:20:00Z");
        PaymentStep step = PaymentStep.authorize(
                stepId,
                paymentId,
                1,
                paymentId + ":1:AUTHORIZE",
                "{\"amount\":1000,\"currency\":\"EGP\"}",
                alertAt);

        stepRepository.saveAndFlush(step);

        PaymentStep stored = stepRepository.findById(stepId).orElseThrow();
        assertEquals(StepName.AUTHORIZE, stored.step());
        assertEquals(StepStatus.IN_FLIGHT, stored.status());
        assertEquals(paymentId + ":1:AUTHORIZE", stored.pspKey());
        assertEquals("{\"amount\": 1000, \"currency\": \"EGP\"}", stored.requestPayload());
        assertNull(stored.responsePayload());
        assertEquals(0, stored.pollCount());
        assertNull(stored.nextPollAt());
        assertNull(stored.captureAlertAt());
        assertEquals(alertAt, stored.stepAlertAt());
        assertNotNull(stored.startedAt());
        assertNotNull(stored.createdAt());

        Instant nextPollAt = Instant.parse("2026-12-04T10:00:03Z");
        stored.markInDoubt("{\"state\":\"PENDING\"}", nextPollAt);
        stepRepository.saveAndFlush(stored);

        PaymentStep inDoubt = stepRepository.findById(stepId).orElseThrow();
        assertEquals(StepStatus.IN_DUBT, inDoubt.status());
        assertEquals("{\"state\": \"PENDING\"}", inDoubt.responsePayload());
        assertEquals(nextPollAt, inDoubt.nextPollAt());
        assertEquals(0, inDoubt.pollCount());

        Instant secondPollAt = Instant.parse("2026-12-04T10:00:18Z");
        inDoubt.recordPoll("{\"state\":\"PENDING\"}", secondPollAt);
        stepRepository.saveAndFlush(inDoubt);

        PaymentStep polled = stepRepository.findById(stepId).orElseThrow();
        assertEquals(1, polled.pollCount());
        assertEquals(secondPollAt, polled.nextPollAt());

        polled.markDone("{\"state\":\"AUTHORIZED\"}");
        stepRepository.saveAndFlush(polled);

        PaymentStep done = stepRepository.findById(stepId).orElseThrow();
        assertEquals(StepStatus.DONE, done.status());
        assertEquals("{\"state\": \"AUTHORIZED\"}", done.responsePayload());
        assertNull(done.nextPollAt());
        assertNull(done.stepAlertAt());
    }

    @Test
    void stepCanBeResentAfterDoubt() {
        UUID paymentId = insertPayment("step-resend");
        attemptRepository.saveAndFlush(Attempt.active(paymentId, 1));

        PaymentStep step = PaymentStep.capture(
                UUID.randomUUID(),
                paymentId,
                1,
                paymentId + ":1:CAPTURE",
                "{\"paymentId\":\"" + paymentId + "\"}",
                Instant.parse("2026-12-04T10:10:00Z"));
        step.markInDoubt(null, Instant.parse("2026-12-04T10:00:03Z"));
        step.markInFlight();

        assertEquals(StepStatus.IN_FLIGHT, step.status());
        assertNull(step.nextPollAt());

        step.markFailed("{\"code\":\"INVALID_TRANSITION\"}");
        assertEquals(StepStatus.FAILED, step.status());
        assertNull(step.captureAlertAt());
    }

    @Test
    void stepFactoriesEnforcePspKeyRules() {
        UUID paymentId = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> PaymentStep.authorize(UUID.randomUUID(), paymentId, 1, " ", "{}", Instant.now()));
        assertThrows(IllegalArgumentException.class,
                () -> PaymentStep.capture(UUID.randomUUID(), paymentId, 1, null, "{}", Instant.now()));
        assertThrows(IllegalArgumentException.class,
                () -> PaymentStep.voidPayment(UUID.randomUUID(), paymentId, 1, "", "{}", Instant.now()));

        PaymentStep ledger = PaymentStep.ledgerPost(
                UUID.randomUUID(), paymentId, 1, "{\"entries\":[]}");
        assertEquals(StepName.LEDGER_POST, ledger.step());
        assertNull(ledger.pspKey());
    }

    @Test
    void attemptRejectsInvalidTransitions() {
        Attempt attempt = Attempt.active(UUID.randomUUID(), 1);
        attempt.close("DECLINED", Instant.parse("2026-12-04T10:00:00Z"));

        assertThrows(IllegalStateException.class,
                () -> attempt.close("AGAIN", Instant.parse("2026-12-04T10:01:00Z")));
        assertThrows(IllegalArgumentException.class,
                () -> Attempt.active(UUID.randomUUID(), 0));
        assertThrows(IllegalArgumentException.class,
                () -> Attempt.active(UUID.randomUUID(), 1).close("x".repeat(65), Instant.parse("2026-12-04T10:01:00Z")));
    }

    private UUID insertPayment(String suffix) {
        UUID paymentId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                insert into payments (
                    id, client_id, client_key, request_hash, amount_minor, currency,
                    payer_ref, merchant_ref, fee_minor, merchant_amount_minor, fee_account_id,
                    step, step_status, current_attempt, deadline_at, next_action_at,
                    needs_attention, correlation_id, response_snapshot
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid, ?, ?, ?, now(), now(), ?, ?, cast(? as jsonb))
                """,
                paymentId,
                "client-" + suffix,
                "key-" + suffix,
                "hash-" + suffix,
                1000L,
                "EGP",
                "payer",
                "merchant",
                20L,
                980L,
                OrchestratorDatabaseSetup.EGP_FEE_ACCOUNT,
                "RECEIVED",
                "PENDING",
                1,
                false,
                UUID.randomUUID(),
                "{\"paymentId\":\"" + paymentId + "\",\"status\":\"processing\"}");
        return paymentId;
    }
}
