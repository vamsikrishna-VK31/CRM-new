package com.crmnew.notifications;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class NotificationSandbox {
    record Delivery(UUID requestId, SandboxDelivery.Channel channel, SandboxDelivery.Scenario scenario,
                    SandboxDelivery.State status, int attempts, Instant createdAt, Instant updatedAt,
                    String requestedBy, String lastAttemptBy) {
        static Delivery from(SandboxDelivery delivery) {
            return new Delivery(delivery.requestId, delivery.channel, delivery.scenario, delivery.status,
                delivery.attempts, delivery.createdAt, delivery.updatedAt, delivery.requestedBy, delivery.lastAttemptBy);
        }
    }

    record Workspace(boolean enabled, List<Delivery> messages) {}
    record TestNotice(UUID requestId, SandboxDelivery.Channel channel, SandboxDelivery.Scenario scenario) {}

    private final boolean enabled;
    private final SandboxDeliveries deliveries;
    private final EntityManager database;
    private final TransactionTemplate newTransaction;

    NotificationSandbox(@Value("${crm.notification-sandbox-enabled:${CRM_NOTIFICATION_SANDBOX_ENABLED:false}}") boolean enabled,
                        SandboxDeliveries deliveries, EntityManager database, PlatformTransactionManager transactions) {
        this.enabled = enabled;
        this.deliveries = deliveries;
        this.database = database;
        this.newTransaction = new TransactionTemplate(transactions);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    Workspace workspace() {
        return new Workspace(enabled, enabled
            ? deliveries.findTop50ByOrderByCreatedAtDescRequestIdDesc().stream().map(Delivery::from).toList()
            : List.of());
    }

    void requireEnabled() {
        if (!enabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification sandbox is disabled.");
    }

    Delivery record(TestNotice notice, String actor) {
        requireEnabled();
        var existing = deliveries.findById(notice.requestId());
        if (existing.isPresent()) return replay(notice, existing.get());
        try {
            return newTransaction.execute(tx -> {
                var delivery = new SandboxDelivery(notice.requestId(), notice.channel(), notice.scenario(), actor, now());
                database.persist(delivery);
                return Delivery.from(delivery);
            });
        } catch (DataIntegrityViolationException conflict) {
            // A matching request inserted by a concurrent transaction is visible after the failed transaction rolled back.
            return replay(notice, deliveries.findById(notice.requestId()).orElseThrow(() -> conflict));
        }
    }

    Delivery retry(UUID id, String actor) {
        requireEnabled();
        deliveries.completeRetry(id, SandboxDelivery.State.RETRY_PENDING,
            SandboxDelivery.State.SIMULATED_DELIVERED, now(), actor);
        var current = deliveries.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (current.status == SandboxDelivery.State.SUPPRESSED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A suppressed message cannot be retried.");
        }
        return Delivery.from(current);
    }

    private static Delivery replay(TestNotice request, SandboxDelivery existing) {
        if (request.channel() != existing.channel || request.scenario() != existing.scenario) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This request ID was used for a different test notice.");
        }
        return Delivery.from(existing);
    }

    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
}
