package com.crmnew.staff;

import jakarta.validation.Valid;
import java.security.Principal;
import java.time.LocalDate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/employees")
class EmployeeController {
    private final StaffService staff;
    EmployeeController(StaffService staff){this.staff=staff;}

    @GetMapping
    ResponseEntity<StaffService.Found<StaffService.EmployeeRow>> list(@RequestParam(defaultValue="false") boolean activeOnly,
                @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(staff.employees(activeOnly,page,size));
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    StaffService.EmployeeRow create(@Valid @RequestBody StaffService.EmployeeInput input){return staff.create(input);}
    @PutMapping("/{id}")
    StaffService.EmployeeRow update(@PathVariable long id,@Valid @RequestBody StaffService.EmployeeInput input){return staff.update(id,input);}
    @GetMapping("/attendance")
    ResponseEntity<StaffService.Found<StaffService.AttendanceRow>> attendance(@RequestParam(required=false) Long employeeId,
                @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(staff.attendance(employeeId,page,size));
    }
    @PutMapping("/{id}/attendance/{date}")
    StaffService.AttendanceRow record(@PathVariable long id,@PathVariable @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
                                     @Valid @RequestBody StaffService.AttendanceInput input,Principal actor){
        return staff.record(id,date,input,actor.getName());
    }

    @ExceptionHandler({DataIntegrityViolationException.class,OptimisticLockingFailureException.class})
    void conflict(){throw new ResponseStatusException(HttpStatus.CONFLICT,"Employee or attendance already exists or changed");}
}
