package com.abdelrahman.orchestrator.dto;

import java.util.UUID;

public record PaymentResponse(UUID paymentId, String status) {
}
