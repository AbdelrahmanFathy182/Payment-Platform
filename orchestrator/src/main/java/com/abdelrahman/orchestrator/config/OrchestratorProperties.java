package com.abdelrahman.orchestrator.config;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.abdelrahman.orchestrator.domain.PaymentCurrency;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

@Validated
@ConfigurationProperties(prefix = "orchestrator")
public record OrchestratorProperties(
        @Valid @NotNull Timing timing,
        @Valid @NotNull Fee fee,
        @Valid @NotNull Credentials credentials,
        @Valid @NotNull Psp psp) {

    public record Timing(
            @NotNull Duration fastPollInterval,
            @NotNull Duration fastPollWindow,
            @NotNull Duration slowPollInterval,
            @NotNull Duration hardStop,
            @NotNull Duration paymentDeadline,
            @NotNull Duration captureDelay,
            @NotNull Duration captureAlert,
            @NotNull Duration authorizeAlert,
            @NotNull Duration voidAlert,
            @Min(1) int attemptCap,
            @NotNull Duration firstAttemptDelay,
            @NotNull Duration secondAttemptDelay,
            @NotNull Duration idempotencyTtl) {
    }

    public record Fee(
            @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal rate,
            @NotNull RoundingMode rounding,
            @NotEmpty Map<PaymentCurrency, UUID> accounts) {

        @AssertTrue(message = "EGP and USD fee accounts are required")
        public boolean isAccountsComplete() {
            return accounts != null
                    && accounts.containsKey(PaymentCurrency.EGP)
                    && accounts.containsKey(PaymentCurrency.USD);
        }
    }

    public record Credentials(
            @Valid @NotNull Basic client,
            @Valid @NotNull Basic psp,
            @Valid @NotNull Basic ledger) {
    }

    public record Basic(@NotBlank String username, @NotBlank String password) {
    }

    public record Psp(
            @NotNull URI baseUrl,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout) {
    }
}
