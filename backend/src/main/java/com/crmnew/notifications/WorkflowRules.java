package com.crmnew.notifications;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class WorkflowRules {
    record Rule(WorkflowAlert.Type type, boolean enabled, int advanceDays, long revision,
                String changedBy, Instant changedAt) {}
    record Change(@NotNull Boolean enabled, @NotNull @Min(0) @Max(14) Integer advanceDays,
                  @NotNull @PositiveOrZero Long revision) {}

    private final EntityManager db;

    WorkflowRules(EntityManager db) { this.db = db; }

    static boolean supportsAdvance(WorkflowAlert.Type type) {
        return type == WorkflowAlert.Type.TASK_DUE || type == WorkflowAlert.Type.LEAD_FOLLOWUP;
    }

    private static Rule view(WorkflowAlert.Type type, WorkflowRule row) {
        return row == null ? new Rule(type, true, 0, 0, null, null)
                : new Rule(type, row.enabled, row.advanceDays, row.revision, row.changedBy, row.changedAt);
    }

    @Transactional(readOnly = true)
    Map<WorkflowAlert.Type, Rule> snapshot() {
        var stored = db.createQuery("from WorkflowRule", WorkflowRule.class).getResultList()
                .stream().collect(Collectors.toMap(r -> r.type, r -> r));
        return Arrays.stream(WorkflowAlert.Type.values())
                .collect(Collectors.toUnmodifiableMap(type -> type, type -> view(type, stored.get(type))));
    }

    @Transactional(readOnly = true)
    List<Rule> list() {
        var current = snapshot();
        return Arrays.stream(WorkflowAlert.Type.values()).map(current::get).toList();
    }

    @Transactional
    Rule change(WorkflowAlert.Type type, Change change, String actor) {
        if (!supportsAdvance(type) && change.advanceDays() != 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only due-date reminders can run early.");
        var row = db.find(WorkflowRule.class, type, LockModeType.PESSIMISTIC_WRITE);
        var before = view(type, row);
        if (before.revision() != change.revision())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Rule changed. Refresh and review its current settings.");
        if (before.enabled() == change.enabled() && before.advanceDays() == change.advanceDays())
            return before;
        boolean insert = row == null;
        if (insert) {
            row = new WorkflowRule();
            row.type = type;
        }
        row.revision = before.revision() + 1;
        row.enabled = change.enabled();
        row.advanceDays = change.advanceDays();
        row.changedBy = actor;
        row.changedAt = Instant.now();
        if (insert) db.persist(row);
        db.flush();
        return view(type, row);
    }
}
