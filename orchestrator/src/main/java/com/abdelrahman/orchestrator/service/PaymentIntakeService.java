package com.abdelrahman.orchestrator.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.abdelrahman.orchestrator.config.OrchestratorProperties;
import com.abdelrahman.orchestrator.domain.ClientIdempotency;
import com.abdelrahman.orchestrator.domain.ClientIdempotencyId;
import com.abdelrahman.orchestrator.domain.FeeBreakdown;
import com.abdelrahman.orchestrator.domain.FeeCalculator;
import com.abdelrahman.orchestrator.domain.Payment;
import com.abdelrahman.orchestrator.domain.PaymentCurrency;
import com.abdelrahman.orchestrator.dto.CreatePaymentRequest;
import com.abdelrahman.orchestrator.dto.PaymentResponse;
import com.abdelrahman.orchestrator.exception.IdempotencyConflictException;
import com.abdelrahman.orchestrator.repository.ClientIdempotencyRepository;
import com.abdelrahman.orchestrator.repository.PaymentRepository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class PaymentIntakeService {

    private static final String STATUS_PROCESSING = "processing";

    private final PaymentRepository paymentRepository;
    private final ClientIdempotencyRepository idempotencyRepository;
    private final OrchestratorProperties properties;
    private final FeeCalculator feeCalculator;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public PaymentIntakeService(
            PaymentRepository paymentRepository,
            ClientIdempotencyRepository idempotencyRepository,
            OrchestratorProperties properties,
            FeeCalculator feeCalculator,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.paymentRepository = paymentRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.properties = properties;
        this.feeCalculator = feeCalculator;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public PaymentResponse create(
            String clientId,
            String idempotencyKey,
            CreatePaymentRequest request) {
        if (request.currency() == null) {
            throw new IllegalArgumentException("Currency is required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key is required");
        }

        UUID feeAccountId = feeAccountFor(request.currency());
        String requestHash = requestHash(idempotencyKey, request);
        ClientIdempotencyId idempotencyId = new ClientIdempotencyId(clientId, idempotencyKey);

        Optional<ClientIdempotency> existing = idempotencyRepository.findById(idempotencyId);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }

        try {
            return transactionTemplate.execute(status -> createNew(
                    clientId,
                    idempotencyKey,
                    request,
                    requestHash,
                    feeAccountId,
                    idempotencyId));
        } catch (DataIntegrityViolationException e) {
            ClientIdempotency winner = idempotencyRepository.findById(idempotencyId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Duplicate payment exists without an idempotency record: " + idempotencyId));
            return replay(winner, requestHash);
        }
    }

    private PaymentResponse createNew(
            String clientId,
            String idempotencyKey,
            CreatePaymentRequest request,
            String requestHash,
            UUID feeAccountId,
            ClientIdempotencyId idempotencyId) {
        Optional<ClientIdempotency> existing = idempotencyRepository.findById(idempotencyId);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }

        Instant now = clock.instant();
        UUID paymentId = UUID.randomUUID();
        FeeBreakdown fee = feeCalculator.calculate(request.amount(), properties.fee());
        PaymentResponse response = new PaymentResponse(paymentId, STATUS_PROCESSING);
        String snapshot = write(response);

        paymentRepository.saveAndFlush(new Payment(
                paymentId,
                clientId,
                idempotencyKey,
                requestHash,
                request.amount(),
                request.currency().name(),
                request.payer(),
                request.merchant(),
                fee.feeMinor(),
                fee.merchantAmountMinor(),
                feeAccountId,
                UUID.randomUUID(),
                now.plus(properties.timing().paymentDeadline()),
                now,
                snapshot));

        idempotencyRepository.saveAndFlush(new ClientIdempotency(
                idempotencyId,
                paymentId,
                requestHash,
                snapshot,
                now.plus(properties.timing().idempotencyTtl())));

        return response;
    }

    private UUID feeAccountFor(PaymentCurrency currency) {
        UUID accountId = properties.fee().accounts().get(currency);
        if (accountId == null) {
            throw new IllegalStateException("No fee account configured for " + currency);
        }
        return accountId;
    }

    private PaymentResponse replay(ClientIdempotency existing, String requestHash) {
        if (!existing.requestHash().equals(requestHash)) {
            throw new IdempotencyConflictException("Idempotency key reused with a different request");
        }
        if (existing.responseSnapshot() == null) {
            throw new IllegalStateException("Idempotency record has no response snapshot");
        }
        return read(existing.responseSnapshot());
    }

    private String requestHash(String idempotencyKey, CreatePaymentRequest request) {
        String canonical = "v2\u001f"
                + idempotencyKey
                + "\u001f" + request.currency().name()
                + "\u001f" + request.amount()
                + "\u001f" + request.payer()
                + "\u001f" + request.merchant();

        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String write(PaymentResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize payment response", e);
        }
    }

    private PaymentResponse read(String snapshot) {
        try {
            return objectMapper.readValue(snapshot, PaymentResponse.class);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize payment response", e);
        }
    }
}
