package com.crmnew.staff;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/employees/{employeeId}/assignments")
class StaffAssignmentController {
    private final StaffAssignmentService assignments;
    StaffAssignmentController(StaffAssignmentService assignments){this.assignments=assignments;}

    @GetMapping
    ResponseEntity<StaffAssignmentService.Listing> list(@PathVariable long employeeId,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assignments.list(employeeId,page,size));
    }

    @GetMapping("/history")
    ResponseEntity<StaffAssignmentService.HistoryPage> history(@PathVariable long employeeId,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assignments.history(employeeId,page,size));
    }

    @PostMapping
    ResponseEntity<StaffAssignmentService.Row> assign(@PathVariable long employeeId,
        @Valid @RequestBody StaffAssignmentService.Request body,Principal actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assignments.assign(employeeId,body,actor.getName()));
    }

    @PostMapping("/{id}/release")
    ResponseEntity<StaffAssignmentService.Row> release(@PathVariable long employeeId,@PathVariable long id,
        @Valid @RequestBody StaffAssignmentService.Release body,Principal actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assignments.release(employeeId,id,body,actor.getName()));
    }
}
