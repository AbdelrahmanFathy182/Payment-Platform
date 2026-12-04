package com.abdelrahman.orchestrator.client.psp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.abdelrahman.orchestrator.domain.PaymentCurrency;

import tools.jackson.databind.ObjectMapper;

class HttpPspClientTests {

    private static final String BASE_URL = "http://psp.test";
    private static final UUID PSP_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String KEY = "key-1";

    private MockRestServiceServer server;
    private HttpPspClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpPspClient(builder.build(), new ObjectMapper());
    }

    @AfterEach
    void verifyServer() {
        server.verify();
    }

    @Test
    void authorizeSendsBodyAndConfirmsMatchingResponse() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", KEY))
                .andExpect(content().json("{\"amount\":1000,\"currency\":\"EGP\"}"))
                .andRespond(withSuccess(payment("AUTHORIZED", 1000, "EGP"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.CONFIRMED, result.classification());
        assertEquals(PspState.AUTHORIZED, result.state());
        assertEquals(PSP_ID, result.pspPaymentId());
        assertEquals(1000L, result.amountMinor());
        assertEquals(PaymentCurrency.EGP, result.currency());
    }

    @Test
    void authorizeDeclineIsTerminalDecline() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withSuccess(payment("DECLINED", 1000, "EGP"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.DECLINED, result.classification());
        assertEquals(PspState.DECLINED, result.state());
    }

    @Test
    void pendingResponseIsPendingNotFailure() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withSuccess(payment("PENDING", 1000, "EGP"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.PENDING, result.classification());
        assertEquals(PspState.PENDING, result.state());
    }

    @Test
    void temporaryFailureIsTransient() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                        .body("{\"code\":\"TEMPORARY_FAILURE\",\"message\":\"retry\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.TRANSIENT, result.classification());
        assertEquals("TEMPORARY_FAILURE", result.errorCode());
    }

    @Test
    void timeoutIsInDoubt() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withException(new IOException("read timed out")));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.IN_DOUBT, result.classification());
        assertEquals("TRANSPORT_FAILURE", result.errorCode());
    }

    @Test
    void serverErrorIsInDoubt() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("{\"code\":\"INTERNAL\",\"message\":\"boom\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.IN_DOUBT, result.classification());
    }

    @Test
    void invalidTransitionIsInDoubt() {
        server.expect(requestTo(BASE_URL + "/payments/" + PSP_ID + "/capture"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", KEY))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .body("{\"code\":\"INVALID_TRANSITION\",\"message\":\"pending\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        PspCallResult result = client.capture(KEY, PSP_ID, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.IN_DOUBT, result.classification());
        assertEquals("INVALID_TRANSITION", result.errorCode());
    }

    @Test
    void keyReuseIsABug() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .body("{\"code\":\"IDEMPOTENCY_KEY_REUSED\",\"message\":\"reused\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.BUG, result.classification());
        assertEquals("IDEMPOTENCY_KEY_REUSED", result.errorCode());
    }

    @Test
    void notFoundOnWriteIsHardError() {
        server.expect(requestTo(BASE_URL + "/payments/" + PSP_ID + "/void"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .body("{\"code\":\"PAYMENT_NOT_FOUND\",\"message\":\"missing\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        PspCallResult result = client.voidPayment(KEY, PSP_ID, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.HARD_ERROR, result.classification());
    }

    @Test
    void notFoundOnQueryIsInDoubt() {
        server.expect(requestTo(BASE_URL + "/payments?key=" + KEY))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .body("{\"code\":\"PAYMENT_NOT_FOUND\",\"message\":\"missing\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        PspCallResult result = client.queryByKey(KEY);

        assertEquals(PspClassification.IN_DOUBT, result.classification());
    }

    @Test
    void queryReportsCurrentState() {
        server.expect(requestTo(BASE_URL + "/payments?key=" + KEY))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(payment("CAPTURED", 1000, "EGP"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.queryByKey(KEY);

        assertEquals(PspClassification.CONFIRMED, result.classification());
        assertEquals(PspState.CAPTURED, result.state());
    }

    @Test
    void mismatchedAmountIsABug() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withSuccess(payment("AUTHORIZED", 999, "EGP"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.BUG, result.classification());
        assertEquals("AMOUNT_MISMATCH", result.errorCode());
    }

    @Test
    void mismatchedCurrencyIsABug() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withSuccess(payment("AUTHORIZED", 1000, "USD"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.BUG, result.classification());
        assertEquals("CURRENCY_MISMATCH", result.errorCode());
    }

    @Test
    void mismatchedPaymentIdOnCaptureIsABug() {
        UUID otherId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        server.expect(requestTo(BASE_URL + "/payments/" + PSP_ID + "/capture"))
                .andRespond(withSuccess(payment(otherId, "CAPTURED", 1000, "EGP"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.capture(KEY, PSP_ID, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.BUG, result.classification());
        assertEquals("PSP_PAYMENT_ID_MISMATCH", result.errorCode());
    }

    @Test
    void unexpectedStateIsABug() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withSuccess(payment("CAPTURED", 1000, "EGP"), MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.BUG, result.classification());
        assertEquals("UNEXPECTED_STATE:CAPTURED", result.errorCode());
    }

    @Test
    void unreadableSuccessBodyIsInDoubt() {
        server.expect(requestTo(BASE_URL + "/payments"))
                .andRespond(withSuccess("not-json", MediaType.APPLICATION_JSON));

        PspCallResult result = client.authorize(KEY, 1000, PaymentCurrency.EGP);

        assertEquals(PspClassification.IN_DOUBT, result.classification());
        assertEquals("UNREADABLE_RESPONSE", result.errorCode());
        assertNull(result.pspPaymentId());
    }

    private static String payment(String state, long amount, String currency) {
        return payment(PSP_ID, state, amount, currency);
    }

    private static String payment(UUID id, String state, long amount, String currency) {
        return """
                {"id":"%s","state":"%s","amount":%d,"currency":"%s","declineReason":null}
                """.formatted(id, state, amount, currency);
    }
}
