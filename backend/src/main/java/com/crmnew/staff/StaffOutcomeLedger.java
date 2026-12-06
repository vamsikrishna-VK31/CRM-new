package com.crmnew.staff;

import com.crmnew.contacts.Contact;
import com.crmnew.orders.SalesOrder;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Captures the first observed terminal event while the workflow owns the target record lock. */
@Service
public class StaffOutcomeLedger {
    private final EntityManager db;

    StaffOutcomeLedger(EntityManager db){this.db=db;}

    @Transactional(propagation=Propagation.MANDATORY)
    public void recordLead(long id,Contact.Stage before,Contact.Stage after){
        if(before!=after&&(after==Contact.Stage.WON||after==Contact.Stage.LOST))
            record(StaffAssignment.Kind.LEAD,id,after.name(),Instant.now());
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void recordOrder(long id,SalesOrder.State state,Instant at){
        if(state==SalesOrder.State.DELIVERED||state==SalesOrder.State.SHORT_CLOSED||state==SalesOrder.State.CANCELLED)
            record(StaffAssignment.Kind.ORDER,id,state.name(),at);
    }

    private void record(StaffAssignment.Kind kind,long id,String state,Instant at){
        // Callers hold a write lock on the target. Assignment and release use the same lock.
        if(!db.createQuery("""
            select o.id from StaffOutcome o where o.targetKind=:kind and o.targetId=:target
            """,Long.class).setParameter("kind",kind).setParameter("target",id).setMaxResults(1).getResultList().isEmpty())return;

        String target = kind==StaffAssignment.Kind.LEAD ? "leadId" : "orderId";
        var assignment=db.createQuery("select a from StaffAssignment a where a.active=true and a."+target+"=:id",
                StaffAssignment.class).setParameter("id",id).setMaxResults(1).getResultList().stream().findFirst().orElse(null);
        var event=new StaffOutcome();
        event.targetKind=kind;event.targetId=id;event.outcome=state;event.recordedAt=at;
        if(assignment!=null){
            event.employeeId=(Long)db.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(assignment.employee);
            event.assignmentId=assignment.id;event.assignmentVersion=assignment.version;event.assignedAt=assignment.assignedAt;
        }
        db.persist(event);
    }
}
