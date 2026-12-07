package com.crmnew.notifications;

import com.crmnew.contacts.Contact;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.crmnew.notifications.WorkflowReminders.BUSINESS_ZONE;

@Service
class CustomWorkflowEngine {
    private static final int BATCH_PER_RULE=25, CATCH_UP_DAYS=7;
    private final EntityManager db;
    private final TransactionTemplate transaction;

    CustomWorkflowEngine(EntityManager db,PlatformTransactionManager manager) {
        this.db=db;
        transaction=new TransactionTemplate(manager);
    }

    int scan(Instant now) {
        var enabled=db.createQuery("""
            select w.id from CustomWorkflow w where w.enabled=true order by w.id
            """,Long.class).setMaxResults(CustomWorkflows.MAX_RULES).getResultList();
        int count=0;
        for(long id:enabled){
            Integer recorded=transaction.execute(status->record(id,now));
            if(recorded!=null) count+=recorded;
        }
        return count;
    }

    private int record(long id,Instant now) {
        // Holds the same per-rule lock as edits, and serializes scanners across app replicas.
        var rule=db.find(CustomWorkflow.class,id,LockModeType.PESSIMISTIC_WRITE);
        if(rule==null || !rule.enabled || rule.changedAt.isAfter(now)) return 0;
        boolean dated=WorkflowRules.supportsAdvance(rule.triggerType);
        LocalDate today=now.atZone(BUSINESS_ZONE).toLocalDate();
        LocalDate earliest=today.minusDays(CATCH_UP_DAYS);
        var effectiveDay=rule.changedAt.atZone(BUSINESS_ZONE).toLocalDate();
        if(effectiveDay.isAfter(earliest)) earliest=effectiveDay;
        Instant cutoff=now.minus(CATCH_UP_DAYS,ChronoUnit.DAYS);
        if(rule.changedAt.isAfter(cutoff)) cutoff=rule.changedAt;
        String source=switch(rule.triggerType) {
            case TASK_DUE -> """
                select t.id,t.dueDate from CrmTask t
                where t.state=OPEN and t.dueDate between :first and :last
                """;
            case LEAD_FOLLOWUP -> """
                select t.id,t.followUp from Contact t
                where t.kind=LEAD and (t.stage is null or (t.stage<>WON and t.stage<>LOST))
                  and t.followUp between :first and :last
                """;
            case NEW_CUSTOMER -> """
                select t.id,t.createdAt from Contact t where t.kind=CUSTOMER and t.createdAt between :first and :last
                """;
            case NEW_ORDER -> """
                select t.id,t.createdAt from SalesOrder t where t.createdAt between :first and :last
                """;
        };
        String key=switch(rule.triggerType) {
            case TASK_DUE -> "t.dueDate";
            case LEAD_FOLLOWUP -> "t.followUp";
            case NEW_CUSTOMER,NEW_ORDER -> "t.createdAt";
        };
        String condition=switch(rule.conditionType) {
            case ANY -> "";
            case LINKED_TASK -> " and t.contactId is not null";
            case LEAD_STAGE -> " and t.stage=:value";
            case MIN_RATING -> " and t.rating>=:value";
            case MIN_ORDER_TOTAL -> " and t.total>=:value";
        };
        var query=db.createQuery(source + condition + " " + """
            and not exists(select r.id from CustomWorkflowRun r where r.ruleId=:rule
                             and r.triggerType=:trigger and r.subjectId=t.id
            """ + (dated ? " and r.occurrenceDate="+key : "") + ") order by "+key+",t.id",Object[].class)
            .setParameter("rule",id).setParameter("trigger",rule.triggerType).setMaxResults(BATCH_PER_RULE);
        if(dated) query.setParameter("first",earliest).setParameter("last",today.plusDays(rule.advanceDays));
        else query.setParameter("first",cutoff).setParameter("last",now);
        switch(rule.conditionType) {
            case LEAD_STAGE -> query.setParameter("value",Contact.Stage.valueOf(rule.conditionValue));
            case MIN_RATING -> query.setParameter("value",Integer.valueOf(rule.conditionValue));
            case MIN_ORDER_TOTAL -> query.setParameter("value",new BigDecimal(rule.conditionValue));
            default -> {}
        }
        var candidates=query.getResultList();
        for(var c:candidates) {
            LocalDate occurrence=dated ? (LocalDate)c[1] : ((Instant)c[1]).atZone(BUSINESS_ZONE).toLocalDate();
            db.persist(new CustomWorkflowRun(rule,(Long)c[0],occurrence,now,dated ? occurrence : null));
        }
        return candidates.size();
    }
}
