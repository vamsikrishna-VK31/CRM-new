package com.crmnew.analytics;

import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/analytics")
class FinanceAnalyticsController {
    private final FinanceAnalyticsService analytics;
    private final ObservedFinanceInputs inputs;
    FinanceAnalyticsController(FinanceAnalyticsService analytics,ObservedFinanceInputs inputs){
        this.analytics=analytics;
        this.inputs=inputs;
    }

    @GetMapping
    ResponseEntity<FinanceAnalyticsService.Overview> view(@RequestParam(defaultValue="30") int days,Authentication actor){
        var overview=analytics.view(days);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview.withInputs(
                inputs.state(overview.period().from(),overview.period().through().plusDays(1),actor)));
    }

    @PostMapping("/expense-disbursements")
    ResponseEntity<ObservedFinanceInputs.DisbursementView> record(@Valid @RequestBody ObservedFinanceInputs.DisbursementInput input,Authentication actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inputs.record(input,actor));
    }

    @PostMapping("/inventory-valuations")
    ResponseEntity<ObservedFinanceInputs.ValuationView> record(@Valid @RequestBody ObservedFinanceInputs.ValuationInput input,Authentication actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inputs.record(input,actor));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail ruledOut(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(),error.getReason()==null?"Unable to complete this analytics operation.":error.getReason());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail conflict(){
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"A concurrent entry used this reference or valuation date. Reload and check the records.");
    }
}
