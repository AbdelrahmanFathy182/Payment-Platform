package com.abdelrahman.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.abdelrahman.orchestrator.domain.PaymentCurrency;
import com.abdelrahman.orchestrator.dto.CreatePaymentRequest;
import com.abdelrahman.orchestrator.dto.PaymentResponse;
import com.abdelrahman.orchestrator.exception.IdempotencyConflictException;
import com.abdelrahman.orchestrator.service.PaymentIntakeService;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class PaymentIntakeTests extends OrchestratorDatabaseSetup {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentIntakeService paymentIntakeService;

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM client_idempotency");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void createRecordsIntentWithFeeSplit() throws Exception {
        String key = key();
        String body = json(15000L, "EGP", "payer-1", "merchant-1");

        String responseBody = mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        PaymentResponse response = objectMapper.readValue(responseBody, PaymentResponse.class);
        assertNotNull(response.paymentId());
        assertEquals("processing", response.status());

        UUID paymentId = response.paymentId();
        assertEquals(15000L, queryLong("SELECT amount_minor FROM payments WHERE id = ?", paymentId));
        assertEquals(300L, queryLong("SELECT fee_minor FROM payments WHERE id = ?", paymentId));
        assertEquals(14700L, queryLong("SELECT merchant_amount_minor FROM payments WHERE id = ?", paymentId));
        assertEquals(feeAccountId(PaymentCurrency.EGP), jdbcTemplate.queryForObject(
                "SELECT fee_account_id FROM payments WHERE id = ?", UUID.class, paymentId));
        assertEquals("RECEIVED", jdbcTemplate.queryForObject(
                "SELECT step FROM payments WHERE id = ?", String.class, paymentId));

        String hash = jdbcTemplate.queryForObject(
                "SELECT request_hash FROM client_idempotency WHERE client_id = ? AND client_key = ?",
                String.class,
                "orchestrator-client",
                key);
        assertNotNull(hash);
        assertEquals(64, hash.length());
    }

    @Test
    void usdUsesUsdFeeAccount() throws Exception {
        String key = key();
        String body = json(10000L, "USD", "payer-usd", "merchant-usd");

        String responseBody = mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        UUID paymentId = objectMapper.readValue(responseBody, PaymentResponse.class).paymentId();
        assertEquals(feeAccountId(PaymentCurrency.USD), jdbcTemplate.queryForObject(
                "SELECT fee_account_id FROM payments WHERE id = ?", UUID.class, paymentId));
        assertEquals(200L, queryLong("SELECT fee_minor FROM payments WHERE id = ?", paymentId));
    }

    @Test
    void sameKeyAndBodyReplaysOriginalPayment() {
        CreatePaymentRequest request = request(15000L, PaymentCurrency.EGP, "payer-2", "merchant-2");
        String key = key();

        PaymentResponse first = paymentIntakeService.create("client-a", key, request);
        PaymentResponse second = paymentIntakeService.create("client-a", key, request);

        assertEquals(first.paymentId(), second.paymentId());
        assertEquals(1L, queryLong(
                "SELECT COUNT(*) FROM payments WHERE client_id = ? AND client_key = ?",
                "client-a",
                key));
    }

    @Test
    void differentKeysWithSameBodyProduceDifferentHashes() {
        CreatePaymentRequest request = request(15000L, PaymentCurrency.EGP, "payer-hash", "merchant-hash");
        String firstKey = key();
        String secondKey = key();

        paymentIntakeService.create("client-hash", firstKey, request);
        paymentIntakeService.create("client-hash", secondKey, request);

        assertNotEquals(
                requestHash("client-hash", firstKey),
                requestHash("client-hash", secondKey));
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() {
        CreatePaymentRequest first = request(15000L, PaymentCurrency.EGP, "payer-3", "merchant-3");
        String key = key();
        paymentIntakeService.create("client-b", key, first);

        CreatePaymentRequest changed = new CreatePaymentRequest(
                16000L,
                first.currency(),
                first.payer(),
                first.merchant());

        assertThrows(IdempotencyConflictException.class,
                () -> paymentIntakeService.create("client-b", key, changed));
    }

    @Test
    void sameKeyWithDifferentBodyReturnsConflict() throws Exception {
        String key = key();
        String firstBody = json(15000L, "EGP", "payer-conflict", "merchant-conflict");
        String changedBody = json(16000L, "EGP", "payer-conflict", "merchant-conflict");

        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(firstBody))
                .andExpect(status().isAccepted());

        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changedBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void concurrentDuplicateCreatesOnePayment() throws Exception {
        CreatePaymentRequest request = request(15000L, PaymentCurrency.USD, "payer-4", "merchant-4");
        String key = key();
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Callable<PaymentResponse> task = () -> {
                start.await();
                return paymentIntakeService.create("client-c", key, request);
            };

            Future<PaymentResponse> first = workers.submit(task::call);
            Future<PaymentResponse> second = workers.submit(task::call);
            start.countDown();

            assertEquals(first.get().paymentId(), second.get().paymentId());
            assertEquals(1L, queryLong(
                    "SELECT COUNT(*) FROM payments WHERE client_id = ? AND client_key = ?",
                    "client-c",
                    key));
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void withoutBasicAuthIsUnauthorized() throws Exception {
        mockMvc.perform(post("/payments")
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(15000L, "EGP", "payer-5", "merchant-5")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongBasicAuthIsUnauthorized() throws Exception {
        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "wrong-password"))
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(15000L, "EGP", "payer-6", "merchant-6")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unsupportedCurrencyIsBadRequest() throws Exception {
        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(15000L, "GBP", "payer-7", "merchant-7")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void malformedJsonIsBadRequest() throws Exception {
        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void nonPositiveAmountIsBadRequest() throws Exception {
        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(0L, "EGP", "payer-10", "merchant-10")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void missingIdempotencyHeaderIsBadRequest() throws Exception {
        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(15000L, "EGP", "payer-8", "merchant-8")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_HEADER"));
    }

    @Test
    void blankIdempotencyHeaderIsBadRequest() throws Exception {
        mockMvc.perform(post("/payments")
                        .with(httpBasic("orchestrator-client", "orchestrator-client-pass"))
                        .header("Idempotency-Key", " ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(15000L, "EGP", "payer-9", "merchant-9")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    private String key() {
        return "key-" + UUID.randomUUID();
    }

    private CreatePaymentRequest request(long amount, PaymentCurrency currency, String payer, String merchant) {
        return new CreatePaymentRequest(amount, currency, payer, merchant);
    }

    private String json(long amount, String currency, String payer, String merchant) {
        return """
                {"amount":%d,"currency":"%s","payer":"%s","merchant":"%s"}
                """.formatted(amount, currency, payer, merchant);
    }

    private String requestHash(String clientId, String key) {
        return jdbcTemplate.queryForObject(
                "SELECT request_hash FROM client_idempotency WHERE client_id = ? AND client_key = ?",
                String.class,
                clientId,
                key);
    }

    private long queryLong(String sql, Object... arguments) {
        return jdbcTemplate.queryForObject(sql, Long.class, arguments);
    }
}
