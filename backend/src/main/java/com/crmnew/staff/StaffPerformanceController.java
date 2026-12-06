package com.crmnew.staff;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/employees/{employeeId}/performance")
class StaffPerformanceController {
    private final StaffPerformance performance;
    StaffPerformanceController(StaffPerformance performance){this.performance=performance;}

    @GetMapping
    ResponseEntity<StaffPerformance.Summary> read(@PathVariable long employeeId,
        @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(performance.read(employeeId,from,to,page,size));
    }
}
