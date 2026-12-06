package com.crmnew.staff;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class StaffPerformance {
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Asia/Kolkata");
    private final EmployeeRepository employees;
    private final JdbcTemplate jdbc;

    StaffPerformance(EmployeeRepository employees,JdbcTemplate jdbc){
        this.employees=employees;this.jdbc=jdbc;
    }

    record AttendanceCounts(long present,long halfDay,long absent,long leave) {}
    record AssignmentCounts(long started,long released) {}
    record Outcomes(long wonLeads,long lostLeads,long fullyDeliveredOrders,long partlyDeliveredClosedOrders,long cancelledOrders) {}
    record Event(long id,String kind,long recordId,String outcome,Instant recordedAt) {}
    record Summary(LocalDate from,LocalDate to,AttendanceCounts attendance,AssignmentCounts assignments,Outcomes outcomes,
                   List<Event> evidence,int page,int size,boolean hasNext) {}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    Summary read(long employeeId,LocalDate from,LocalDate to,int page,int size){
        if(from.isAfter(to)||to.isAfter(LocalDate.now(BUSINESS_ZONE))||from.getYear()<1900
                ||ChronoUnit.DAYS.between(from,to)>365||page<0||page>10000||size<1||size>100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Use a period of up to 366 IST days ending today or earlier and valid pagination");
        if(!employees.existsById(employeeId))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Employee not found");
        var start=from.atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        var end=to.plusDays(1).atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        var attendance=jdbc.queryForObject("""
                select count(case when status='PRESENT' then 1 end),count(case when status='HALF_DAY' then 1 end),
                  count(case when status='ABSENT' then 1 end),count(case when status='LEAVE' then 1 end)
                from crm_attendance where employee_id=? and attendance_date between ? and ?
                """,(rs,n)->new AttendanceCounts(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4)),employeeId,from,to);
        long activeStarted=jdbc.queryForObject("select count(*) from crm_staff_assignment "
                        +"where active=true and employee_id=? and assigned_at>=? and assigned_at<?",
                Long.class,employeeId,start,end);
        var history=jdbc.queryForObject("""
                select count(case when h.assigned_at>=? and h.assigned_at<? then 1 end),
                  count(case when h.released_at>=? and h.released_at<? then 1 end)
                from (
                """+StaffAssignmentService.HISTORY_SOURCE+") h where h.employee_id=?",
                (rs,n)->new AssignmentCounts(activeStarted+rs.getLong(1),rs.getLong(2)),start,end,start,end,employeeId);
        var outcomes=jdbc.queryForObject("""
                select count(case when target_kind='LEAD' and outcome='WON' then 1 end),
                  count(case when target_kind='LEAD' and outcome='LOST' then 1 end),
                  count(case when target_kind='ORDER' and outcome='DELIVERED' then 1 end),
                  count(case when target_kind='ORDER' and outcome='SHORT_CLOSED' then 1 end),
                  count(case when target_kind='ORDER' and outcome='CANCELLED' then 1 end)
                from crm_staff_outcome where employee_id=? and recorded_at>=? and recorded_at<?
                """,(rs,n)->new Outcomes(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5)),
                employeeId,start,end);
        var events=jdbc.query("""
                select id,target_kind,target_id,outcome,recorded_at from crm_staff_outcome
                where employee_id=? and recorded_at>=? and recorded_at<? order by recorded_at desc,id desc limit ? offset ?
                """,(rs,n)->new Event(rs.getLong("id"),rs.getString("target_kind"),rs.getLong("target_id"),
                rs.getString("outcome"),rs.getObject("recorded_at",OffsetDateTime.class).toInstant()),
                employeeId,start,end,size+1,(long)page*size);
        return new Summary(from,to,attendance,history,outcomes,List.copyOf(events.subList(0,Math.min(events.size(),size))),
                page,size,page<10000&&events.size()>size);
    }
}
