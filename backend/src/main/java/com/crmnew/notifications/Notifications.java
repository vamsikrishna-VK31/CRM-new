package com.crmnew.notifications;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Notifications {
    record Alert(String key, String type, String severity, String title, String detail,
                 LocalDate dueDate, boolean read) {
        Alert withRead(boolean read) { return new Alert(key, type, severity, title, detail, dueDate, read); }
    }
    record Inbox(List<Alert> alerts, int unreadInPreview, int previewLimitPerSource) {}
    private static final int LIMIT = 20;
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private final EntityManager db;
    private final NotificationReadRepository markers;
    private final WorkflowRules rules;

    Notifications(EntityManager db, NotificationReadRepository markers, WorkflowRules rules) {
        this.db = db;
        this.markers = markers;
        this.rules = rules;
    }

    @Transactional(readOnly = true)
    Inbox read(String username) {
        var alerts = current();
        Set<String> read = alerts.isEmpty() ? Set.of() : markers.findByUsernameAndAlertKeyIn(username,
                alerts.stream().map(Alert::key).toList()).stream().map(r -> r.alertKey).collect(Collectors.toSet());
        return new Inbox(alerts.stream().map(a -> a.withRead(read.contains(a.key()))).toList(), alerts.size() - read.size(), LIMIT);
    }

    @Transactional
    void markRead(String username, String key) {
        if (markers.existsByUsernameAndAlertKey(username, key)) return;
        if (current().stream().noneMatch(a -> key.equals(a.key()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert is no longer in the inbox");
        }
        var marker = new NotificationRead();
        marker.username = username;
        marker.alertKey = key;
        marker.readAt = Instant.now();
        markers.saveAndFlush(marker);
    }

    @Transactional(readOnly = true)
    boolean isRead(String username, String key) {
        return markers.existsByUsernameAndAlertKey(username, key);
    }

    private List<Alert> current() {
        LocalDate today = LocalDate.now(ZONE);
        List<Alert> alerts = new ArrayList<>();
        db.createQuery("""
                select p.id,p.name,p.sku,p.reorderLevel,p.version,coalesce(sum(m.quantity),0),coalesce(max(m.id),0)
                from Product p left join StockMovement m on m.productId=p.id
                where p.active=true group by p.id,p.name,p.sku,p.reorderLevel,p.version
                having coalesce(sum(m.quantity),0)<=p.reorderLevel
                order by coalesce(sum(m.quantity),0),p.id
                """, Object[].class).setMaxResults(LIMIT).getResultList().forEach(r -> {
            long units = ((Number) r[5]).longValue();
            alerts.add(new Alert(key("stock", r[0], r[4], r[6]), "LOW_STOCK", units <= 0 ? "critical" : "warning",
                    r[1] + (units <= 0 ? " is out of stock" : " is low on stock"),
                    "SKU " + r[2] + " · " + units + " units available · Reorder level " + r[3], null, false));
        });
        db.createQuery("""
                select t.id,t.title,t.dueDate,t.version from CrmTask t
                where t.state=OPEN and t.dueDate<:today order by t.dueDate,t.id
                """, Object[].class).setParameter("today", today).setMaxResults(LIMIT).getResultList().forEach(r ->
            alerts.add(new Alert(key("task", r[0], r[3]), "OVERDUE_TASK", "warning",
                    "Overdue task: " + r[1], "This task is still open.", (LocalDate) r[2], false)));
        db.createQuery("""
                select i.id,i.number,i.dueDate,i.total-sum(s.paid)-sum(s.credited),sum(coalesce(s.version,0)) from Invoice i
                left join InvoiceLine l on l.invoiceId=i.id join Sale s on s.id=coalesce(l.saleId,i.saleId)
                where i.dueDate<:today and (l.saleId is not null or i.lineCount=1)
                group by i.id,i.number,i.dueDate,i.total
                having i.total>sum(s.paid)+sum(s.credited)
                order by i.dueDate,i.id
                """, Object[].class).setParameter("today", today).setMaxResults(LIMIT).getResultList().forEach(r ->
            alerts.add(new Alert(key("invoice", r[0], r[4]), "OVERDUE_INVOICE", "warning",
                    "Overdue invoice " + r[1], "₹" + ((BigDecimal) r[3]).toPlainString() + " outstanding",
                    (LocalDate) r[2], false)));
        addWorkflow(alerts,today);
        db.createQuery("""
                from CustomWorkflowRun r where r.recordedAt>=:since order by r.recordedAt desc,r.id desc
                """,CustomWorkflowRun.class)
          .setParameter("since",Instant.now().minus(14,ChronoUnit.DAYS)).setMaxResults(LIMIT).getResultList()
          .forEach(r -> {
              String event=switch(r.triggerType) {
                  case TASK_DUE -> "Task #"+r.subjectId+" due";
                  case LEAD_FOLLOWUP -> "Lead #"+r.subjectId+" follow-up";
                  case NEW_CUSTOMER -> "New customer #"+r.subjectId;
                  case NEW_ORDER -> "New sales pipeline record #"+r.subjectId;
              };
              alerts.add(new Alert(key("custom",r.id,0),"CUSTOM_WORKFLOW",
                  r.actionType==CustomWorkflow.Action.FLAG ? "warning" : "info",
                  r.ruleName,event,r.dueDate,false));
          });
        return List.copyOf(alerts);
    }

    private void addWorkflow(List<Alert> alerts,LocalDate today){
        var config=rules.snapshot();
        var task=config.get(WorkflowAlert.Type.TASK_DUE);
        if(task.enabled()) workflow(alerts,today,task, """
                select w.id,t.title,w.occurrenceDate from WorkflowAlert w join CrmTask t on t.id=w.subjectId
                where w.workspaceKey=:workspace and w.type=:type and w.occurrenceDate >= :first
                  and w.occurrenceDate between :today and :through and t.state=OPEN and t.dueDate=w.occurrenceDate
                order by w.occurrenceDate desc,w.id desc
                """,true);
        var lead=config.get(WorkflowAlert.Type.LEAD_FOLLOWUP);
        if(lead.enabled()) workflow(alerts,today,lead, """
                select w.id,c.name,w.occurrenceDate from WorkflowAlert w join Contact c on c.id=w.subjectId
                where w.workspaceKey=:workspace and w.type=:type and w.occurrenceDate >= :first
                  and c.kind=LEAD and w.occurrenceDate<=:through and c.followUp=w.occurrenceDate and (c.stage is null or (c.stage<>WON and c.stage<>LOST))
                order by w.occurrenceDate desc,w.id desc
                """,false);
        var customer=config.get(WorkflowAlert.Type.NEW_CUSTOMER);
        if(customer.enabled()) workflow(alerts,today,customer, """
                select w.id,c.name,w.occurrenceDate from WorkflowAlert w join Contact c on c.id=w.subjectId
                where w.workspaceKey=:workspace and w.type=:type and w.occurrenceDate >= :first and c.kind=CUSTOMER
                order by w.occurrenceDate desc,w.id desc
                """,false);
        var order=config.get(WorkflowAlert.Type.NEW_ORDER);
        if(order.enabled()) workflow(alerts,today,order, """
                select w.id,o.id,w.occurrenceDate from WorkflowAlert w join SalesOrder o on o.id=w.subjectId
                where w.workspaceKey=:workspace and w.type=:type and w.occurrenceDate >= :first
                order by w.occurrenceDate desc,w.id desc
                """,false);
    }

    private void workflow(List<Alert> alerts,LocalDate today,WorkflowRules.Rule rule,String jpql,boolean todayOnly){
        var type=rule.type();
        var query=db.createQuery(jpql,Object[].class).setParameter("workspace",WorkflowReminders.WORKSPACE)
                .setParameter("type",type).setParameter("first",today.minusDays(14));
        if(todayOnly)query.setParameter("today",today);
        if(WorkflowRules.supportsAdvance(type))query.setParameter("through",today.plusDays(rule.advanceDays()));
        query.setMaxResults(LIMIT).getResultList().forEach(r->{
            String key=key("workflow",r[0],0);
            var day=(LocalDate)r[2];
            Alert alert=switch(type){
                case TASK_DUE -> new Alert(key,type.name(),"warning","Task due: "+r[1],day.isAfter(today)?"Advance reminder for an open task.":"This task is scheduled for today.",day,false);
                case LEAD_FOLLOWUP -> new Alert(key,type.name(),"warning","Follow up with "+r[1],"The lead is still open.",day,false);
                case NEW_CUSTOMER -> new Alert(key,type.name(),"info","New customer: "+r[1],"Customer record created on "+day+".",null,false);
                case NEW_ORDER -> new Alert(key,type.name(),"info","New sales pipeline record #"+r[1],"Record started on "+day+". It may still be a quotation.",null,false);
            };
            alerts.add(alert);
        });
    }

    private static String key(String source, Object id, Object... revisions) {
        StringBuilder out = new StringBuilder(source).append('-').append(id);
        for (Object item : revisions) out.append('-').append(item == null ? "0" : item);
        return out.toString();
    }
}
