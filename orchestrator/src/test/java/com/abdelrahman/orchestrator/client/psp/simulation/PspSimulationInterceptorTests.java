package com.abdelrahman.orchestrator.client.psp.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Map;
import java.util.Random;
import java.util.random.RandomGenerator;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.client.MockClientHttpRequest;

import com.abdelrahman.orchestrator.client.psp.simulation.PspSimulationRandomizer.Config;
import com.abdelrahman.orchestrator.client.psp.simulation.PspSimulationRandomizer.Mode;

class PspSimulationInterceptorTests {

    private static final String SIMULATE_HEADER = "X-Simulate";

    @Test
    void addsSimulationHeaderToAuthorize() {
        MockClientHttpRequest request = request(HttpMethod.POST, "http://psp/payments");

        intercept(request, Map.of(Mode.DECLINE, 1), 0);

        assertEquals("DECLINE", request.getHeaders().getFirst(SIMULATE_HEADER));
    }

    @Test
    void neverAddsSimulationHeaderToQueries() {
        MockClientHttpRequest request = request(HttpMethod.GET, "http://psp/payments?key=p:1:AUTHORIZE");

        intercept(request, Map.of(Mode.DECLINE, 1), 0);

        assertNull(request.getHeaders().getFirst(SIMULATE_HEADER));
    }

    @Test
    void doesNotSendAuthorizeOnlyModesToCaptureOrVoid() {
        MockClientHttpRequest capture = request(HttpMethod.POST, "http://psp/payments/abc/capture");
        MockClientHttpRequest voidRequest = request(HttpMethod.POST, "http://psp/payments/abc/void");

        intercept(capture, Map.of(Mode.DECLINE, 1, Mode.PENDING, 1), 0);
        intercept(voidRequest, Map.of(Mode.DECLINE, 1, Mode.PENDING, 1), 0);

        assertNull(capture.getHeaders().getFirst(SIMULATE_HEADER));
        assertNull(voidRequest.getHeaders().getFirst(SIMULATE_HEADER));
    }

    @Test
    void sendsCaptureEligibleModesToCaptureAndVoid() {
        MockClientHttpRequest capture = request(HttpMethod.POST, "http://psp/payments/abc/capture");
        MockClientHttpRequest voidRequest = request(HttpMethod.POST, "http://psp/payments/abc/void");

        intercept(capture, Map.of(Mode.TEMP_FAILURE, 1), 0);
        intercept(voidRequest, Map.of(Mode.RESPONSE_LOST, 1), 0);

        assertEquals("TEMP_FAILURE", capture.getHeaders().getFirst(SIMULATE_HEADER));
        assertEquals("RESPONSE_LOST", voidRequest.getHeaders().getFirst(SIMULATE_HEADER));
    }

    @Test
    void noSimulationMeansNoHeaderRatherThanLiteralNone() {
        MockClientHttpRequest request = request(HttpMethod.POST, "http://psp/payments");

        intercept(request, Map.of(Mode.NONE, 1), 0);

        assertNull(request.getHeaders().getFirst(SIMULATE_HEADER));
    }

    private static void intercept(MockClientHttpRequest request, Map<Mode, Integer> weights, int pick) {
        PspSimulationRandomizer randomizer = new PspSimulationRandomizer(
                new Config(weights, 3, 25L), fixedInt(pick));
        try {
            new PspSimulationInterceptor(randomizer).intercept(request, new byte[0], (req, body) -> null);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static MockClientHttpRequest request(HttpMethod method, String uri) {
        return new MockClientHttpRequest(method, URI.create(uri));
    }

    private static RandomGenerator fixedInt(int value) {
        return new Random() {
            @Override
            public int nextInt(int bound) {
                return value;
            }
        };
    }
}
