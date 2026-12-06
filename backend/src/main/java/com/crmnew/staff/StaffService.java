package com.crmnew.staff;

import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class StaffService {
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Asia/Kolkata");
    private final EmployeeRepository employees;
    private final AttendanceRepository attendance;
    StaffService(EmployeeRepository employees,AttendanceRepository attendance){this.employees=employees;this.attendance=attendance;}

    public record EmployeeInput(@NotBlank @Pattern(regexp="[a-zA-Z0-9][a-zA-Z0-9_-]{0,31}") String employeeCode,
        @NotBlank @Size(max=180) String name,@NotBlank @Size(max=120) String department,
        @Email @Size(max=254) String email,@NotNull Boolean active,@PositiveOrZero Long version) {}
    public record AttendanceInput(@NotNull Attendance.Status status,@PositiveOrZero Long version) {}
    public record EmployeeRow(Long id,Long version,String employeeCode,String name,String department,String email,
                              boolean active,Instant createdAt) {}
    public record AttendanceRow(Long id,Long version,Long employeeId,String employeeCode,String employeeName,
                                LocalDate attendanceDate,String status,String recordedBy,Instant recordedAt) {}
    public record Found<T>(List<T> rows,int page,int size,boolean hasNext) {}

    private Pageable page(int page,int size,Sort sort){
        if(page<0||page>10000||size<1||size>100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid employee page");
        return PageRequest.of(page,size,sort);
    }

    @Transactional(readOnly=true)
    public Found<EmployeeRow> employees(boolean activeOnly,int page,int size){
        Pageable p=page(page,size,Sort.by(Sort.Order.asc("name"),Sort.Order.asc("id")));
        return found(activeOnly?employees.findByActiveTrue(p):employees.findAllBy(p),StaffService::row);
    }

    @Transactional
    public EmployeeRow create(EmployeeInput i){
        Employee e=new Employee();
        String code=code(i);
        if(employees.existsByEmployeeCodeIgnoreCase(code)) throw conflict("This employee code is already used");
        apply(e,i,code);e.createdAt=Instant.now();
        return row(employees.saveAndFlush(e));
    }

    @Transactional
    public EmployeeRow update(long id,EmployeeInput i){
        Employee e=getEmployee(id);
        if(!Objects.equals(e.version,i.version)) throw conflict("Employee changed; refresh before editing");
        String code=code(i);
        if(employees.existsByEmployeeCodeIgnoreCaseAndIdNot(code,id)) throw conflict("This employee code is already used");
        apply(e,i,code);
        return row(employees.saveAndFlush(e));
    }

    @Transactional(readOnly=true)
    public Found<AttendanceRow> attendance(Long employeeId,int page,int size) {
        Pageable p=page(page,size,Sort.by(Sort.Order.desc("attendanceDate"),Sort.Order.desc("id")));
        Slice<Attendance> result=employeeId==null?attendance.findAllBy(p):attendance.findByEmployeeId(employeeId,p);
        Set<Long> ids=new HashSet<>();
        result.forEach(a->ids.add(a.employeeId));
        Map<Long,Employee> byId=new HashMap<>();
        employees.findAllById(ids).forEach(e->byId.put(e.id,e));
        return found(result,a->row(a,byId.get(a.employeeId)));
    }

    @Transactional
    public AttendanceRow record(long id,LocalDate date,AttendanceInput i,String actor) {
        if(date.getYear()<1900 || date.isAfter(LocalDate.now(BUSINESS_ZONE)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Attendance must not have a future date");
        Employee e=getEmployee(id);
        Optional<Attendance> existing=attendance.findByEmployeeIdAndAttendanceDate(id,date);
        Attendance a;
        if(existing.isPresent()){
            a=existing.get();
            if(!Objects.equals(a.version,i.version)) throw conflict("Attendance exists or changed; refresh before editing");
        } else {
            if(i.version!=null) throw conflict("Attendance was changed; refresh");
            if(!e.active) throw conflict("Cannot add attendance for an inactive employee");
            a=new Attendance();a.employeeId=id;a.attendanceDate=date;
        }
        a.status=i.status;a.recordedBy=actor;a.recordedAt=Instant.now();
        return row(attendance.saveAndFlush(a),e);
    }

    private Employee getEmployee(long id){return employees.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Employee not found"));}
    private static String code(EmployeeInput i){return i.employeeCode.toUpperCase(Locale.ROOT);}
    private static void apply(Employee e,EmployeeInput i,String code){
        e.employeeCode=code;e.name=i.name.strip();e.department=i.department.strip();
        e.email=i.email==null||i.email.isBlank()?null:i.email.strip();e.active=i.active;
    }
    private static EmployeeRow row(Employee e){return new EmployeeRow(e.id,e.version,e.employeeCode,e.name,e.department,e.email,e.active,e.createdAt);}
    private static AttendanceRow row(Attendance a,Employee e){return new AttendanceRow(a.id,a.version,a.employeeId,e==null?null:e.employeeCode,
        e==null?null:e.name,a.attendanceDate,a.status.name(),a.recordedBy,a.recordedAt);}
    private static <A,B> Found<B> found(Slice<A> s,Function<A,B> map){
        return new Found<>(s.stream().map(map).toList(),s.getNumber(),s.getSize(),s.hasNext());
    }
    private static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
}
