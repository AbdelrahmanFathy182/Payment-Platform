package com.abdelrahman.orchestrator.client.psp.simulation;

import java.io.IOException;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Adds an {@code X-Simulate} header to outbound PSP write requests.
 *
 * <p>This is the only place that touches the header value. The PSP client is
 * given a preconfigured HTTP client and has no access to the randomizer or the
 * generated value, so payment logic can only react to the responses it gets.</p>
 *
 * <p>Queries never receive the header: the simulator rejects simulation on
 * queries. {@code DECLINE} and {@code PENDING} are only sent on authorize,
 * because the simulator rejects them on capture and void.</p>
 */
public final class PspSimulationInterceptor implements ClientHttpRequestInterceptor {

    private static final String SIMULATE_HEADER = "X-Simulate";
    private static final String CAPTURE_SUFFIX = "/capture";
    private static final String VOID_SUFFIX = "/void";

    private final PspSimulationRandomizer randomizer;

    public PspSimulationInterceptor(PspSimulationRandomizer randomizer) {
        this.randomizer = randomizer;
    }

    @Override
    public ClientHttpResponse intercept(
            HttpRequest request,
            byte[] body,
            ClientHttpRequestExecution execution) throws IOException {
        randomizer.next(callOf(request))
                .ifPresent(value -> request.getHeaders().set(SIMULATE_HEADER, value));
        return execution.execute(request, body);
    }

    private static PspSimulationRandomizer.Call callOf(HttpRequest request) {
        if (request.getMethod() != HttpMethod.POST) {
            return PspSimulationRandomizer.Call.QUERY;
        }

        String path = request.getURI().getPath();
        if (path.endsWith(CAPTURE_SUFFIX)) {
            return PspSimulationRandomizer.Call.CAPTURE;
        }
        if (path.endsWith(VOID_SUFFIX)) {
            return PspSimulationRandomizer.Call.VOID;
        }
        return PspSimulationRandomizer.Call.AUTHORIZE;
    }
}
