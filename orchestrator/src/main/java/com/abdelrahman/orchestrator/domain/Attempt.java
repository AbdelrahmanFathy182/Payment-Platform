package com.abdelrahman.orchestrator.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "attempts")
public class Attempt {

    @EmbeddedId
    private AttemptId id;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AttemptStatus status;

    @Column(name = "closed_reason")
    private String closedReason;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected Attempt() {
    }

    private Attempt(AttemptId id, AttemptStatus status) {
        this.id = id;
        this.status = status;
    }

    public static Attempt active(UUID paymentId, int attemptNo) {
        if (paymentId == null) {
            throw new IllegalArgumentException("Payment id is required");
        }
        if (attemptNo < 1) {
            throw new IllegalArgumentException("Attempt number must be positive");
        }
        return new Attempt(new AttemptId(paymentId, attemptNo), AttemptStatus.ACTIVE);
    }

    public void close(String reason, Instant closedAt) {
        if (status != AttemptStatus.ACTIVE) {
            throw new IllegalStateException("Attempt is already closed");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Closure reason is required");
        }
        if (reason.length() > 64) {
            throw new IllegalArgumentException("Closure reason must be at most 64 characters");
        }
        if (closedAt == null) {
            throw new IllegalArgumentException("Closure time is required");
        }

        this.status = AttemptStatus.CLOSED;
        this.closedReason = reason;
        this.closedAt = closedAt;
    }

    public AttemptId id() {
        return id;
    }

    public UUID paymentId() {
        return id.paymentId();
    }

    public int attemptNo() {
        return id.attemptNo();
    }

    public AttemptStatus status() {
        return status;
    }

    public boolean isActive() {
        return status == AttemptStatus.ACTIVE;
    }

    public String closedReason() {
        return closedReason;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant closedAt() {
        return closedAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Attempt that)) {
            return false;
        }
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
