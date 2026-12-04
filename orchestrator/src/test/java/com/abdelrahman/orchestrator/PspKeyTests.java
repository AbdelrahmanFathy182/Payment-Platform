package com.abdelrahman.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.abdelrahman.orchestrator.domain.PspKey;
import com.abdelrahman.orchestrator.domain.StepName;

class PspKeyTests {

    @Test
    void buildsDeterministicKeyForPspSteps() {
        UUID paymentId = UUID.fromString("00000000-0000-0000-0000-000000000123");

        PspKey authorize = PspKey.authorize(paymentId, 2);
        PspKey capture = PspKey.capture(paymentId, 2);
        PspKey voidPayment = PspKey.voidPayment(paymentId, 2);

        assertEquals("00000000-0000-0000-0000-000000000123:2:AUTHORIZE", authorize.value());
        assertEquals("00000000-0000-0000-0000-000000000123:2:CAPTURE", capture.value());
        assertEquals("00000000-0000-0000-0000-000000000123:2:VOID", voidPayment.value());
        assertEquals(authorize.value(), authorize.toString());
    }

    @Test
    void ofUsesStepName() {
        UUID paymentId = UUID.fromString("00000000-0000-0000-0000-000000000999");

        PspKey key = PspKey.of(paymentId, 1, StepName.AUTHORIZE);

        assertEquals(paymentId, key.paymentId());
        assertEquals(1, key.attemptNo());
        assertEquals(StepName.AUTHORIZE, key.step());
        assertEquals("00000000-0000-0000-0000-000000000999:1:AUTHORIZE", key.value());
    }

    @Test
    void sameInputsProduceEqualKeys() {
        UUID paymentId = UUID.randomUUID();

        PspKey first = PspKey.capture(paymentId, 3);
        PspKey second = PspKey.of(paymentId, 3, StepName.CAPTURE);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void differentAttemptOrStepProducesDifferentKey() {
        UUID paymentId = UUID.randomUUID();

        assertEquals("00000000-0000-0000-0000-000000000001:1:AUTHORIZE",
                PspKey.authorize(UUID.fromString("00000000-0000-0000-0000-000000000001"), 1).value());
        assertFalse(PspKey.authorize(paymentId, 1).equals(PspKey.authorize(paymentId, 2)));
        assertFalse(PspKey.authorize(paymentId, 1).equals(PspKey.capture(paymentId, 1)));
    }

    @Test
    void rejectsNonPspStepsAndInvalidInput() {
        UUID paymentId = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class, () -> PspKey.of(paymentId, 1, StepName.LEDGER_POST));
        assertThrows(IllegalArgumentException.class, () -> PspKey.of(null, 1, StepName.AUTHORIZE));
        assertThrows(IllegalArgumentException.class, () -> PspKey.of(paymentId, 0, StepName.AUTHORIZE));
        assertThrows(IllegalArgumentException.class, () -> PspKey.of(paymentId, 1, null));
    }

    @Test
    void reportsWhichStepsUsePspKeys() {
        assertTrue(PspKey.isPspStep(StepName.AUTHORIZE));
        assertTrue(PspKey.isPspStep(StepName.CAPTURE));
        assertTrue(PspKey.isPspStep(StepName.VOID));
        assertFalse(PspKey.isPspStep(StepName.LEDGER_POST));
        assertFalse(PspKey.isPspStep(null));
    }
}
