package com.crmnew.notifications;

import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class WorkflowReminders {
    static final String WORKSPACE="default";
    static final ZoneId BUSINESS_ZONE=ZoneId.of("Asia/Kolkata");
    static final int BATCH=50;
    private static final int CATCHUP_DAYS=7;
    private final EntityManager db;
    private final WorkflowAlertRepository alerts;
    private final WorkflowRules rules;
    private final TransactionTemplate independent;

    WorkflowReminders(EntityManager db,WorkflowAlertRepository alerts,WorkflowRules rules,PlatformTransactionManager transactions){
        this.db=db;this.alerts=alerts;this.rules=rules;
        independent=new TransactionTemplate(transactions);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private record Candidate(WorkflowAlert.Type type,long subjectId,LocalDate occurrenceDate,String sourceActor) {}

    /** Bounded and safe to rerun; the unique database key wins when two instances overlap. */
    int scan(Instant now){
        LocalDate today=now.atZone(BUSINESS_ZONE).toLocalDate(),first=today.minusDays(CATCHUP_DAYS);
        List<Candidate> candidates=candidates(now,today,first);
        int count=0;
        for(var candidate:candidates){
            if(persist(candidate,now))count++;
        }
        return count;
    }

    private List<Candidate> candidates(Instant now,LocalDate today,LocalDate first){
        List<Candidate> result=new ArrayList<>();
        var config=rules.snapshot();
        if(config.get(WorkflowAlert.Type.TASK_DUE).enabled()) due(WorkflowAlert.Type.TASK_DUE, """
                select t.id,t.dueDate,t.createdBy from CrmTask t
                where t.state=OPEN and t.dueDate between :first and :today
                  and not exists(select w.id from WorkflowAlert w where w.workspaceKey=:workspace and w.type=:type
                               and w.subjectId=t.id and w.occurrenceDate=t.dueDate)
                order by t.dueDate,t.id
                """,today.plusDays(config.get(WorkflowAlert.Type.TASK_DUE).advanceDays()),first,result);
        if(config.get(WorkflowAlert.Type.LEAD_FOLLOWUP).enabled()) due(WorkflowAlert.Type.LEAD_FOLLOWUP, """
                select c.id,c.followUp,c.createdBy from Contact c
                where c.kind=LEAD and (c.stage is null or (c.stage<>WON and c.stage<>LOST))
                  and c.followUp between :first and :today
                  and not exists(select w.id from WorkflowAlert w where w.workspaceKey=:workspace and w.type=:type
                               and w.subjectId=c.id and w.occurrenceDate=c.followUp)
                order by c.followUp,c.id
                """,today.plusDays(config.get(WorkflowAlert.Type.LEAD_FOLLOWUP).advanceDays()),first,result);
        Instant cutoff=first.atStartOfDay(BUSINESS_ZONE).toInstant();
        if(config.get(WorkflowAlert.Type.NEW_CUSTOMER).enabled()) newRecords(WorkflowAlert.Type.NEW_CUSTOMER, """
                select c.id,c.createdAt,c.createdBy from Contact c
                where c.kind=CUSTOMER and c.createdAt between :cutoff and :now
                  and not exists(select w.id from WorkflowAlert w where w.workspaceKey=:workspace and w.type=:type and w.subjectId=c.id)
                order by c.createdAt,c.id
                """,cutoff,now,result);
        if(config.get(WorkflowAlert.Type.NEW_ORDER).enabled()) newRecords(WorkflowAlert.Type.NEW_ORDER, """
                select o.id,o.createdAt,o.createdBy from SalesOrder o
                where o.createdAt between :cutoff and :now
                  and not exists(select w.id from WorkflowAlert w where w.workspaceKey=:workspace and w.type=:type and w.subjectId=o.id)
                order by o.createdAt,o.id
                """,cutoff,now,result);
        return result;
    }

    private void due(WorkflowAlert.Type type,String jpql,LocalDate today,LocalDate first,List<Candidate> out){
        db.createQuery(jpql,Object[].class).setParameter("today",today).setParameter("first",first)
            .setParameter("type",type).setParameter("workspace",WORKSPACE).setMaxResults(BATCH).getResultList()
            .forEach(r->out.add(new Candidate(type,(Long)r[0],(LocalDate)r[1],(String)r[2])));
    }

    private void newRecords(WorkflowAlert.Type type,String jpql,Instant cutoff,Instant now,List<Candidate> out){
        db.createQuery(jpql,Object[].class).setParameter("cutoff",cutoff).setParameter("now",now)
            .setParameter("type",type).setParameter("workspace",WORKSPACE).setMaxResults(BATCH).getResultList()
            .forEach(r->out.add(new Candidate(type,(Long)r[0],((Instant)r[1]).atZone(BUSINESS_ZONE).toLocalDate(),(String)r[2])));
    }

    private boolean persist(Candidate candidate,Instant now){
        try {
            return Boolean.TRUE.equals(independent.execute(status->{
                if(exists(candidate))return false;
                WorkflowAlert alert=new WorkflowAlert();
                alert.workspaceKey=WORKSPACE;alert.type=candidate.type();alert.subjectId=candidate.subjectId();
                alert.occurrenceDate=candidate.occurrenceDate();alert.recordedAt=now;
                alert.sourceActor=candidate.sourceActor();alert.processedBy="SYSTEM";
                alerts.saveAndFlush(alert);
                return true;
            }));
        }catch(DataIntegrityViolationException race){
            // This check runs after the independent failed INSERT transaction has rolled back.
            if(exists(candidate))return false;
            throw race;
        }
    }

    private boolean exists(Candidate c){
        return alerts.existsByWorkspaceKeyAndTypeAndSubjectIdAndOccurrenceDate(WORKSPACE,c.type(),c.subjectId(),c.occurrenceDate());
    }
}
