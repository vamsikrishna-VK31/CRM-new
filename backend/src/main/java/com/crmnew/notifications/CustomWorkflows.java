package com.crmnew.notifications;

import com.crmnew.contacts.Contact;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CustomWorkflows {
    static final int MAX_RULES = 50, PAGE = 20;
    record Rule(long id, long revision, String name, WorkflowAlert.Type trigger, CustomWorkflow.Condition condition,
                String conditionValue, CustomWorkflow.Action action, int advanceDays, boolean enabled,
                String changedBy, Instant changedAt) {}
    record Draft(@NotBlank @Size(max=100) String name, @NotNull WorkflowAlert.Type trigger,
                 @NotNull CustomWorkflow.Condition condition, @Size(max=24) String conditionValue,
                 @NotNull CustomWorkflow.Action action, @NotNull @Min(0) @Max(14) Integer advanceDays,
                 @NotNull Boolean enabled, @PositiveOrZero Long revision) {}
    record Run(long id,long revision, String ruleName, WorkflowAlert.Type trigger, CustomWorkflow.Action action,
               long subjectId, LocalDate occurrence, Instant recordedAt) {}
    record History(List<Run> runs, Long nextBefore) {}

    private final EntityManager db;
    CustomWorkflows(EntityManager db) { this.db=db; }

    @Transactional(readOnly=true)
    List<Rule> list() {
        return db.createQuery("from CustomWorkflow w order by w.id",CustomWorkflow.class)
            .setMaxResults(MAX_RULES).getResultList().stream().map(CustomWorkflows::view).toList();
    }

    @Transactional
    Rule create(Draft body, String actor) {
        String value=normalizedValue(body);
        if(body.revision()!=null) throw invalid("New rules do not accept a revision.");
        int slot=db.createQuery("select coalesce(max(w.slot), 0) from CustomWorkflow w",Integer.class).getSingleResult()+1;
        if(slot>MAX_RULES) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "This workspace already has 50 rules. Edit or pause an existing rule.");
        var row=new CustomWorkflow();
        row.slot=slot;
        apply(row,body,value,actor);
        db.persist(row);
        db.persist(new CustomWorkflowRevision(row));
        db.flush();
        return view(row);
    }

    @Transactional
    Rule update(long id, Draft body, String actor) {
        String value=normalizedValue(body);
        if(body.revision()==null) throw invalid("A revision is required when editing a rule.");
        var row=db.find(CustomWorkflow.class,id,LockModeType.PESSIMISTIC_WRITE);
        if(row==null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workflow rule not found.");
        if(row.revision!=body.revision()) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "The rule changed. Reload it before editing.");
        if(row.name.equals(body.name().strip()) && row.triggerType==body.trigger() &&
                row.conditionType==body.condition() && Objects.equals(row.conditionValue,value) &&
                row.actionType==body.action() && row.advanceDays==body.advanceDays() &&
                row.enabled==body.enabled()) return view(row);
        row.revision++;
        apply(row,body,value,actor);
        db.persist(new CustomWorkflowRevision(row));
        db.flush();
        return view(row);
    }

    @Transactional(readOnly=true)
    History history(long id,long before) {
        if(db.find(CustomWorkflow.class,id)==null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Workflow rule not found.");
        var data=db.createQuery("""
            from CustomWorkflowRun r where r.ruleId=:rule and r.id<:before order by r.id desc
            """,CustomWorkflowRun.class).setParameter("rule",id).setParameter("before",before)
            .setMaxResults(PAGE+1).getResultList();
        var runs=data.stream().limit(PAGE).map(r -> new Run(r.id,r.revision,r.ruleName,r.triggerType,
                r.actionType,r.subjectId,r.occurrenceDate,r.recordedAt)).toList();
        return new History(runs,data.size()>PAGE ? runs.getLast().id() : null);
    }

    private static void apply(CustomWorkflow row,Draft d,String value,String actor) {
        row.name=d.name().strip(); row.triggerType=d.trigger(); row.conditionType=d.condition();
        row.conditionValue=value; row.actionType=d.action(); row.advanceDays=d.advanceDays();
        row.enabled=d.enabled(); row.changedBy=actor; row.changedAt=Instant.now();
    }

    static Rule view(CustomWorkflow row) {
        return new Rule(row.id,row.revision,row.name,row.triggerType,row.conditionType,row.conditionValue,
                row.actionType,row.advanceDays,row.enabled,row.changedBy,row.changedAt);
    }

    private static String normalizedValue(Draft d) {
        if(!WorkflowRules.supportsAdvance(d.trigger()) && d.advanceDays()!=0)
            throw invalid("Only dated reminders support days early.");
        if(d.name().strip().isBlank() || d.name().chars().anyMatch(Character::isISOControl))
            throw invalid("Enter a single-line rule name.");
        String value=d.conditionValue();
        if(d.condition()==CustomWorkflow.Condition.ANY) {
            if(value!=null) throw invalid("An unconditional rule does not have a condition value.");
            return null;
        }
        boolean valid=switch(d.trigger()) {
            case TASK_DUE -> d.condition()==CustomWorkflow.Condition.LINKED_TASK && value==null;
            case LEAD_FOLLOWUP -> d.condition()==CustomWorkflow.Condition.LEAD_STAGE && openStage(value);
            case NEW_CUSTOMER -> d.condition()==CustomWorkflow.Condition.MIN_RATING && value!=null && value.matches("[1-5]");
            case NEW_ORDER -> d.condition()==CustomWorkflow.Condition.MIN_ORDER_TOTAL && value!=null &&
                    value.matches("(0|[1-9][0-9]{0,12})([.][0-9]{1,2})?") && new BigDecimal(value).signum()>0;
        };
        if(!valid) throw invalid("The condition or value is not supported for this trigger.");
        return d.condition()==CustomWorkflow.Condition.MIN_ORDER_TOTAL ? new BigDecimal(value).setScale(2).toPlainString() : value;
    }

    private static boolean openStage(String v) {
        if(v==null) return false;
        try {
            var stage=Contact.Stage.valueOf(v);
            return stage!=Contact.Stage.WON && stage!=Contact.Stage.LOST;
        } catch(IllegalArgumentException invalid) { return false; }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }
}
