package com.crmnew.staff;

import jakarta.persistence.*;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class StaffAssignmentService {
    record Request(@NotNull StaffAssignment.Kind kind, @NotNull @Positive Long recordId) {}
    record Release(@NotNull @PositiveOrZero Long version) {}
    record Row(Long id, Long version, StaffAssignment.Kind kind, Long recordId, String label, String state,
               boolean active, Instant assignedAt, String assignedBy, Instant releasedAt) {}
    record Listing(List<Row> rows, int page, int size, boolean hasNext, long activeLeads, long wonLeads,
                   long activeOrders, long deliveredOrders) {}
    record Source(Long id,String label,String state) {}
    record HistoryRow(long id,long assignmentId,StaffAssignment.Kind kind,long recordId,String label,String releaseState,
                      Instant assignedAt,String assignedBy,Instant releasedAt,String releasedBy) {}
    record HistoryPage(List<HistoryRow> rows,int page,int size,boolean hasNext) {}
    private record Target(StaffAssignment.Kind kind,long id) {}

    // Existing H2 files don't run Flyway. Include their surviving legacy rows until archived on reuse.
    static final String HISTORY_SOURCE="""
        select h.id,h.assignment_id,h.employee_id,h.target_kind,h.target_id,h.source_label,h.release_state,
               h.assigned_at,h.assigned_by,h.released_at,h.released_by
          from crm_staff_assignment_history h
        union all
        select -a.id,a.id,a.employee_id,case when a.lead_id is null then 'ORDER' else 'LEAD' end,
               coalesce(a.lead_id,a.order_id),null,null,a.assigned_at,a.assigned_by,a.released_at,a.released_by
          from crm_staff_assignment a
         where not a.active and a.released_at is not null and a.released_by is not null
           and not exists(select 1 from crm_staff_assignment_history h
                           where h.assignment_id=a.id and h.released_version=a.version)
        """;


    private final EntityManager db;
    private final JdbcTemplate jdbc;
    StaffAssignmentService(EntityManager db, JdbcTemplate jdbc){this.db=db;this.jdbc=jdbc;}

    @Transactional(readOnly=true)
    Listing list(long employeeId,int page,int size) {
        employee(employeeId,false);
        if(page<0||page>10000||size<1||size>100) throw error(HttpStatus.BAD_REQUEST,"Invalid page");
        List<Row> rows=jdbc.query("""
          select a.id,a.version,a.lead_id,a.order_id,a.active,a.assigned_at,a.assigned_by,a.released_at,c.name,c.stage,o.state
          from crm_staff_assignment a left join crm_contact c on c.id=a.lead_id
            left join crm_order o on o.id=a.order_id
          where a.employee_id=? order by a.active desc,a.assigned_at desc,a.id desc limit ? offset ?
          """,(rs,ignored)->{
              Long lead=rs.getObject("lead_id",Long.class),order=rs.getObject("order_id",Long.class);
              return new Row(rs.getLong("id"),rs.getLong("version"),lead!=null?StaffAssignment.Kind.LEAD:StaffAssignment.Kind.ORDER,
                  lead!=null?lead:order,lead!=null?rs.getString("name"):orderRef(order),
                  lead!=null?rs.getString("stage"):rs.getString("state"),rs.getBoolean("active"),
                  rs.getTimestamp("assigned_at").toInstant(),rs.getString("assigned_by"),
                  rs.getTimestamp("released_at")==null?null:rs.getTimestamp("released_at").toInstant());
          },employeeId,size+1,(long)page*size);
        var counts=jdbc.queryForObject("""
          select count(a.lead_id),coalesce(sum(case when c.stage='WON' then 1 else 0 end),0),
            count(a.order_id),coalesce(sum(case when o.state='DELIVERED' then 1 else 0 end),0)
          from crm_staff_assignment a left join crm_contact c on c.id=a.lead_id
            left join crm_order o on o.id=a.order_id
          where a.employee_id=? and a.active=true
          """,(rs,n)->new long[]{rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4)},employeeId);
        return new Listing(List.copyOf(rows.subList(0,Math.min(size,rows.size()))),page,size,rows.size()>size,
                counts[0],counts[1],counts[2],counts[3]);
    }

    @Transactional(readOnly=true)
    HistoryPage history(long employeeId,int page,int size){
        employee(employeeId,false);
        if(page<0||page>10000||size<1||size>100) throw error(HttpStatus.BAD_REQUEST,"Invalid page");
        var rows=jdbc.query("select h.* from ("+HISTORY_SOURCE+") h where h.employee_id=? "
                +"order by h.released_at desc,h.id desc limit ? offset ?",
                (rs,n)->{
                    var kind=StaffAssignment.Kind.valueOf(rs.getString("target_kind"));
                    long targetId=rs.getLong("target_id");
                    String label=rs.getString("source_label");
                    if(label==null)label=kind==StaffAssignment.Kind.ORDER?orderRef(targetId):"Lead #"+targetId;
                    return new HistoryRow(rs.getLong("id"),rs.getLong("assignment_id"),kind,targetId,label,
                            rs.getString("release_state"),rs.getObject("assigned_at",OffsetDateTime.class).toInstant(),
                            rs.getString("assigned_by"),rs.getObject("released_at",OffsetDateTime.class).toInstant(),
                            rs.getString("released_by"));
                },employeeId,size+1,(long)page*size);
        return new HistoryPage(List.copyOf(rows.subList(0,Math.min(size,rows.size()))),page,size,page<10000&&rows.size()>size);
    }

    @Transactional
    Row assign(long employeeId,Request input,String actor) {
        Source source=source(input.kind(),input.recordId(),true);
        Employee target=employee(employeeId,true);
        if(!target.active) throw error(HttpStatus.CONFLICT,"Employee is inactive");
        String property=input.kind()==StaffAssignment.Kind.LEAD?"leadId":"orderId";
        var current=db.createQuery("select a from StaffAssignment a where a."+property+"=:id",StaffAssignment.class)
                .setParameter("id",source.id()).setLockMode(LockModeType.PESSIMISTIC_WRITE).setMaxResults(1).getResultList().stream().findFirst().orElse(null);
        if(current!=null&&current.active){
            Long currentEmployee=(Long)db.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(current.employee);
            if(Objects.equals(currentEmployee,employeeId)) return view(current,source,input.kind());
            throw error(HttpStatus.CONFLICT,"Record is already assigned; release it on the current employee first");
        }
        var a=current==null?new StaffAssignment():current;
        if(current!=null) archive(a,new Target(input.kind(),source.id()),null);
        a.employee=target;
        if(current==null) {
            if(input.kind()==StaffAssignment.Kind.LEAD) a.lead=db.getReference(com.crmnew.contacts.Contact.class,source.id());
            else a.order=db.getReference(com.crmnew.orders.SalesOrder.class,source.id());
            a.leadId=input.kind()==StaffAssignment.Kind.LEAD?source.id():null;
            a.orderId=input.kind()==StaffAssignment.Kind.ORDER?source.id():null;
        }
        a.active=true; a.assignedAt=Instant.now(); a.assignedBy=actor; a.releasedAt=null; a.releasedBy=null;
        if(current==null) db.persist(a);
        db.flush();
        return view(a,source,input.kind());
    }

    @Transactional
    Row release(long employeeId,long id,Release input,String actor){
        Target target=jdbc.query("select lead_id,order_id from crm_staff_assignment where id=? and employee_id=?",
                (rs,n)->rs.getObject("lead_id")!=null?new Target(StaffAssignment.Kind.LEAD,rs.getLong("lead_id"))
                        :new Target(StaffAssignment.Kind.ORDER,rs.getLong("order_id")),id,employeeId).stream().findFirst()
                .orElseThrow(()->error(HttpStatus.NOT_FOUND,"Assignment not found for this employee"));
        var source=source(target.kind(),target.id(),true);
        var a=db.find(StaffAssignment.class,id,LockModeType.PESSIMISTIC_WRITE);
        if(a==null||!Objects.equals(db.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(a.employee),employeeId))
            throw error(HttpStatus.NOT_FOUND,"Assignment not found for this employee");
        if(!Objects.equals(a.version,input.version())) throw error(HttpStatus.CONFLICT,"Assignment changed; refresh first");
        if(a.active){
            a.active=false;
            Instant now=Instant.now();
            a.releasedAt=now.isBefore(a.assignedAt)?a.assignedAt:now;
            a.releasedBy=actor;
            db.flush();
            archive(a,target,source);
        }
        return view(a,source,target.kind());
    }

    private void archive(StaffAssignment slot,Target target,Source snapshot){
        if(slot.releasedAt==null||slot.releasedBy==null)return;
        boolean already=db.createQuery("""
            select h.id from StaffAssignmentHistory h where h.assignmentId=:id and h.releasedVersion=:version
            """,Long.class).setParameter("id",slot.id).setParameter("version",slot.version)
            .setMaxResults(1).getResultList().size()>0;
        if(already)return;
        var history=new StaffAssignmentHistory();
        history.assignmentId=slot.id;history.releasedVersion=slot.version;
        history.employeeId=(Long)db.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(slot.employee);
        history.targetKind=target.kind();history.targetId=target.id();
        if(snapshot!=null){history.sourceLabel=snapshot.label();history.releaseState=snapshot.state();}
        history.assignedAt=slot.assignedAt;history.assignedBy=slot.assignedBy;
        history.releasedAt=slot.releasedAt;history.releasedBy=slot.releasedBy;
        db.persist(history);
    }

    private Employee employee(long id,boolean lock){
        var e=lock?db.find(Employee.class,id,LockModeType.PESSIMISTIC_WRITE):db.find(Employee.class,id);
        if(e==null)throw error(HttpStatus.NOT_FOUND,"Employee not found");
        return e;
    }

    private Source source(StaffAssignment.Kind kind,long id,boolean lock){
        String sql=kind==StaffAssignment.Kind.LEAD
                ?"select id,name,stage from crm_contact where id=? and kind='LEAD'"
                :"select id,state,state from crm_order where id=?";
        return jdbc.query(sql+(lock?" for update":""),(rs,n)->new Source(rs.getLong(1),
                    kind==StaffAssignment.Kind.LEAD?rs.getString(2):orderRef(rs.getLong(1)),rs.getString(3)),id)
                .stream().findFirst().orElseThrow(()->error(HttpStatus.NOT_FOUND,"Lead or order not found"));
    }
    private static Row view(StaffAssignment a,Source source,StaffAssignment.Kind kind){
        return new Row(a.id,a.version,kind,source.id(),source.label(),source.state(),a.active,a.assignedAt,a.assignedBy,a.releasedAt);
    }
    private static String orderRef(long id){return String.format(java.util.Locale.ROOT,"ORD-%08d",id);}
    private static ResponseStatusException error(HttpStatus status,String detail){return new ResponseStatusException(status,detail);}
}
