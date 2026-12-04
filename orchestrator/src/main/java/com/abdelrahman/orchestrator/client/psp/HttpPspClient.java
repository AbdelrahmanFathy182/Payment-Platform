package com.abdelrahman.orchestrator.client.psp;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.abdelrahman.orchestrator.domain.PaymentCurrency;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP translation of PSP calls into {@link PspCallResult}.
 *
 * <p>The {@link RestClient} is built elsewhere, including auth and simulation
 * headers. This class sees only the request it sends and the response it gets
 * back; it never reads an {@code X-Simulate} value.</p>
 */
public final class HttpPspClient implements PspClient {

    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    private static final String PAYMENTS_PATH = "/payments";

    private final RestClient http;
    private final ObjectMapper json;

    public HttpPspClient(RestClient http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    @Override
    public PspCallResult authorize(String idempotencyKey, long amountMinor, PaymentCurrency currency) {
        CallContext context = new CallContext(CallKind.AUTHORIZE, null, amountMinor, currency);
        return send(context, () -> http.post()
                .uri(PAYMENTS_PATH)
                .header(IDEMPOTENCY_HEADER, idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", amountMinor, "currency", currency.name()))
                .retrieve()
                .toEntity(String.class));
    }

    @Override
    public PspCallResult capture(
            String idempotencyKey, UUID pspPaymentId, long amountMinor, PaymentCurrency currency) {
        CallContext context = new CallContext(CallKind.CAPTURE, pspPaymentId, amountMinor, currency);
        return send(context, () -> http.post()
                .uri(PAYMENTS_PATH + "/{id}/capture", pspPaymentId)
                .header(IDEMPOTENCY_HEADER, idempotencyKey)
                .retrieve()
                .toEntity(String.class));
    }

    @Override
    public PspCallResult voidPayment(
            String idempotencyKey, UUID pspPaymentId, long amountMinor, PaymentCurrency currency) {
        CallContext context = new CallContext(CallKind.VOID, pspPaymentId, amountMinor, currency);
        return send(context, () -> http.post()
                .uri(PAYMENTS_PATH + "/{id}/void", pspPaymentId)
                .header(IDEMPOTENCY_HEADER, idempotencyKey)
                .retrieve()
                .toEntity(String.class));
    }

    @Override
    public PspCallResult queryByKey(String idempotencyKey) {
        CallContext context = new CallContext(CallKind.QUERY, null, null, null);
        return send(context, () -> http.get()
                .uri(uriBuilder -> uriBuilder.path(PAYMENTS_PATH).queryParam("key", idempotencyKey).build())
                .retrieve()
                .toEntity(String.class));
    }

    private PspCallResult send(CallContext context, Supplier<ResponseEntity<String>> request) {
        try {
            ResponseEntity<String> response = request.get();
            return classify(context, response.getStatusCode().value(), response.getBody());
        } catch (RestClientResponseException exception) {
            return classify(context, exception.getStatusCode().value(), exception.getResponseBodyAsString());
        } catch (ResourceAccessException exception) {
            return PspCallResult.inDoubt("TRANSPORT_FAILURE", null);
        } catch (RestClientException exception) {
            return PspCallResult.inDoubt("CLIENT_FAILURE", null);
        }
    }

    private PspCallResult classify(CallContext context, int status, String body) {
        if (status >= 200 && status < 300) {
            return success(context, body);
        }
        return failure(context, status, body);
    }

    private PspCallResult success(CallContext context, String body) {
        JsonNode node = parse(body);
        PspState state = stateOf(node);
        Snapshot snapshot = snapshotOf(node);

        if (state == null || snapshot == null) {
            return PspCallResult.inDoubt("UNREADABLE_RESPONSE", body);
        }

        String mismatch = mismatch(context, snapshot);
        if (mismatch != null) {
            return PspCallResult.bug(mismatch, body);
        }

        return switch (state) {
            case PENDING -> PspCallResult.pending(
                    snapshot.pspPaymentId(), snapshot.amountMinor(), snapshot.currency(), body);
            case DECLINED -> PspCallResult.declined(
                    snapshot.pspPaymentId(), snapshot.amountMinor(), snapshot.currency(), body);
            case AUTHORIZED, CAPTURED, VOIDED -> {
                if (context.kind() != CallKind.QUERY && state != context.expectedState()) {
                    yield PspCallResult.bug("UNEXPECTED_STATE:" + state, body);
                }
                yield PspCallResult.confirmed(
                        state, snapshot.pspPaymentId(), snapshot.amountMinor(), snapshot.currency(), body);
            }
        };
    }

    private PspCallResult failure(CallContext context, int status, String body) {
        String code = errorCodeOf(parse(body));

        if (status == 404) {
            return context.kind() == CallKind.QUERY
                    ? PspCallResult.inDoubt("PAYMENT_NOT_FOUND", body)
                    : PspCallResult.hardError("PAYMENT_NOT_FOUND", body);
        }
        if (status == 409 && "INVALID_TRANSITION".equals(code)) {
            return PspCallResult.inDoubt("INVALID_TRANSITION", body);
        }
        if (status == 409 && "IDEMPOTENCY_KEY_REUSED".equals(code)) {
            return PspCallResult.bug("IDEMPOTENCY_KEY_REUSED", body);
        }
        if (status == 409) {
            return PspCallResult.inDoubt("CONFLICT", body);
        }
        if (status == 503 && "TEMPORARY_FAILURE".equals(code)) {
            return PspCallResult.transientFailure("TEMPORARY_FAILURE", body);
        }
        if (status >= 500) {
            return PspCallResult.inDoubt("PSP_SERVER_ERROR", body);
        }
        if (status >= 400) {
            return PspCallResult.bug(code == null ? "PSP_CLIENT_ERROR" : code, body);
        }
        return PspCallResult.inDoubt("UNEXPECTED_STATUS:" + status, body);
    }

    private String mismatch(CallContext context, Snapshot snapshot) {
        if (context.expectedPspId() != null && !context.expectedPspId().equals(snapshot.pspPaymentId())) {
            return "PSP_PAYMENT_ID_MISMATCH";
        }
        if (context.expectedAmount() != null && context.expectedAmount() != snapshot.amountMinor()) {
            return "AMOUNT_MISMATCH";
        }
        if (context.expectedCurrency() != null && context.expectedCurrency() != snapshot.currency()) {
            return "CURRENCY_MISMATCH";
        }
        return null;
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return json.readTree(body);
        } catch (JacksonException exception) {
            return null;
        }
    }

    private static PspState stateOf(JsonNode node) {
        if (node == null || !node.has("state") || !node.get("state").isString()) {
            return null;
        }
        try {
            return PspState.valueOf(node.get("state").asString());
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static Snapshot snapshotOf(JsonNode node) {
        if (node == null
                || !node.has("id") || !node.get("id").isString()
                || !node.has("amount") || !node.get("amount").isIntegralNumber()
                || !node.has("currency") || !node.get("currency").isString()) {
            return null;
        }
        try {
            return new Snapshot(
                    UUID.fromString(node.get("id").asString()),
                    node.get("amount").asLong(),
                    PaymentCurrency.valueOf(node.get("currency").asString()));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String errorCodeOf(JsonNode node) {
        if (node == null || !node.has("code") || !node.get("code").isString()) {
            return null;
        }
        return node.get("code").asString();
    }

    private enum CallKind {
        AUTHORIZE,
        CAPTURE,
        VOID,
        QUERY
    }

    private record CallContext(
            CallKind kind,
            UUID expectedPspId,
            Long expectedAmount,
            PaymentCurrency expectedCurrency) {

        PspState expectedState() {
            return switch (kind) {
                case AUTHORIZE -> PspState.AUTHORIZED;
                case CAPTURE -> PspState.CAPTURED;
                case VOID -> PspState.VOIDED;
                case QUERY -> null;
            };
        }
    }

    private record Snapshot(UUID pspPaymentId, long amountMinor, PaymentCurrency currency) {
    }
}
