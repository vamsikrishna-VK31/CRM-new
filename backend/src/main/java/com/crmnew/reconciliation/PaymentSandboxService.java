package com.crmnew.reconciliation;

import static com.crmnew.reconciliation.PaymentSandboxRun.Scenario;
import static com.crmnew.reconciliation.PaymentSandboxRun.Status;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Fixed synthetic events. This service has no provider client or real payment/settlement dependencies. */
@Service
class PaymentSandboxService {
    private static final BigDecimal EXPECTED = new BigDecimal("100.00");
    private static final BigDecimal WRONG = new BigDecimal("95.00");
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private final EntityManager db;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final boolean enabled;

    record Run(String requestId, Scenario scenario, Status status, String syntheticEventId, BigDecimal expectedAmount,
               BigDecimal reportedAmount, BigDecimal matchedAmount, int eventsSeen, Instant createdAt, String requestedBy) {}
    record Workspace(boolean enabled,List<Run> runs) {}
    private record SyntheticCredit(String id, BigDecimal amount) {}

    PaymentSandboxService(EntityManager db, JdbcTemplate jdbc, PlatformTransactionManager manager,
                          @Value("${CRM_PAYMENT_SANDBOX_ENABLED:false}") boolean enabled) {
        this.db=db;
        this.jdbc=jdbc;
        this.transaction=new TransactionTemplate(manager);
        this.enabled=enabled;
    }

    Workspace workspace() {
        if (!enabled) return new Workspace(false,List.of());
        return new Workspace(true,db.createQuery(
                "select r from PaymentSandboxRun r order by r.createdAt desc, r.requestId desc",PaymentSandboxRun.class)
                .setMaxResults(50).getResultList().stream().map(PaymentSandboxService::view).toList());
    }

    Run simulate(UUID id, Scenario scenario, String actor) {
        if (!enabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Payment sandbox is not enabled.");
        String key=id.toString();
        // Distinct concurrent calls can construct the same run; its immutable primary key is the
        // arbitration point. A losing insert must roll back before querying the winning record.
        try {
            return transaction.execute(ignored -> {
                var stored=db.find(PaymentSandboxRun.class,key);
                if (stored != null) return replay(stored,scenario);
                var run=process(key,scenario,actor);
                jdbc.update("""
                    INSERT INTO crm_payment_sandbox_run
                    (request_id,scenario,status,synthetic_event_id,expected_amount,reported_amount,
                     matched_amount,events_seen,created_at,requested_by)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """,run.requestId,run.scenario.name(),run.status.name(),run.syntheticEventId,run.expectedAmount,
                    run.reportedAmount,run.matchedAmount,run.eventsSeen,run.createdAt.atOffset(ZoneOffset.UTC),run.requestedBy);
                return view(run);
            });
        } catch (DuplicateKeyException conflict) {
            var found=db.find(PaymentSandboxRun.class,key);
            if (found==null) throw conflict;
            return replay(found,scenario);
        }
    }

    private static Run replay(PaymentSandboxRun stored,Scenario scenario) {
        if (stored.scenario!=scenario) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This request ID belongs to a different payment sandbox scenario.");
        }
        return view(stored);
    }

    private static PaymentSandboxRun process(String key, Scenario scenario, String actor) {
        var candidate=new SyntheticCredit("synthetic-"+key, scenario==Scenario.AMOUNT_MISMATCH?WRONG:EXPECTED);
        var deliveries=scenario==Scenario.DUPLICATE_EVENT?List.of(candidate,candidate):List.of(candidate);
        var seen=new HashSet<String>();
        var status=Status.MISMATCH;
        BigDecimal matched=ZERO;
        for (var item:deliveries) {
            if (!seen.add(item.id())) {
                status=Status.DUPLICATE_IGNORED;
            } else if (EXPECTED.compareTo(item.amount())==0) {
                matched=matched.add(item.amount());
                status=Status.MATCHED;
            }
        }
        var run=new PaymentSandboxRun();
        run.requestId=key; run.scenario=scenario; run.status=status; run.syntheticEventId=candidate.id();
        run.expectedAmount=EXPECTED; run.reportedAmount=candidate.amount();run.matchedAmount=matched;
        run.eventsSeen=deliveries.size();run.createdAt=Instant.now().truncatedTo(ChronoUnit.MILLIS);run.requestedBy=actor;
        return run;
    }

    private static Run view(PaymentSandboxRun run) {
        return new Run(run.requestId,run.scenario,run.status,run.syntheticEventId,run.expectedAmount,run.reportedAmount,
                run.matchedAmount,run.eventsSeen,run.createdAt,run.requestedBy);
    }
}
