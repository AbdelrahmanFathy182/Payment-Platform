package com.abdelrahman.orchestrator.controller;

import java.security.Principal;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.abdelrahman.orchestrator.dto.ApiError;
import com.abdelrahman.orchestrator.dto.CreatePaymentRequest;
import com.abdelrahman.orchestrator.dto.PaymentResponse;
import com.abdelrahman.orchestrator.exception.IdempotencyConflictException;
import com.abdelrahman.orchestrator.service.PaymentIntakeService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/payments")
public class PaymentController {

    private final PaymentIntakeService paymentIntakeService;

    public PaymentController(PaymentIntakeService paymentIntakeService) {
        this.paymentIntakeService = paymentIntakeService;
    }

    @PostMapping
    ResponseEntity<PaymentResponse> create(
            Principal principal,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(paymentIntakeService.create(principal.getName(), idempotencyKey, request));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    ResponseEntity<ApiError> conflict(IdempotencyConflictException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiError("IDEMPOTENCY_CONFLICT", exception.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiError> badRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest()
                .body(new ApiError("INVALID_REQUEST", exception.getMessage()));
    }
}
