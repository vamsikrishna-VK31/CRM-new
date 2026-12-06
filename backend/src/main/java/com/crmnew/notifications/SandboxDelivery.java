package com.crmnew.notifications;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** An audit record for a synthetic delivery; there is deliberately no recipient or content field. */
@Entity
@Table(name = "crm_notification_sandbox_delivery", indexes = @Index(
    name = "ix_notification_sandbox_recent", columnList = "created_at,request_id"))
class SandboxDelivery {
    enum Channel { EMAIL, SMS }
    enum Scenario { DELIVER, RETRY_ONCE, SUPPRESS }
    enum State { SIMULATED_DELIVERED, RETRY_PENDING, SUPPRESSED }

    @Id @Column(name = "request_id", updatable = false) UUID requestId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 5, updatable = false) Channel channel;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 12, updatable = false) Scenario scenario;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 24) State status;
    @Column(nullable = false) int attempts;
    @Column(name = "created_at", nullable = false, updatable = false) Instant createdAt;
    @Column(name = "updated_at", nullable = false) Instant updatedAt;
    @Column(name = "requested_by", nullable = false, length = 80, updatable = false) String requestedBy;
    @Column(name = "last_attempt_by", length = 80) String lastAttemptBy;

    protected SandboxDelivery() {}

    SandboxDelivery(UUID requestId, Channel channel, Scenario scenario, String actor, Instant now) {
        this.requestId = requestId;
        this.channel = channel;
        this.scenario = scenario;
        this.status = switch (scenario) {
            case DELIVER -> State.SIMULATED_DELIVERED;
            case RETRY_ONCE -> State.RETRY_PENDING;
            case SUPPRESS -> State.SUPPRESSED;
        };
        this.createdAt = this.updatedAt = now;
        this.requestedBy = actor;
        this.attempts = status == State.SUPPRESSED ? 0 : 1;
        this.lastAttemptBy = attempts == 0 ? null : actor;
    }
}
