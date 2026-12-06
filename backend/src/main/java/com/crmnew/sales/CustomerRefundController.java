package com.crmnew.sales;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/payments/{paymentId}/refunds")
class CustomerRefundController {
    private final CustomerRefundService refunds;
    CustomerRefundController(CustomerRefundService refunds){this.refunds=refunds;}

    @GetMapping
    ResponseEntity<CustomerRefundService.History> history(@PathVariable long paymentId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(refunds.history(paymentId,page,size));
    }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CustomerRefundService.Refund record(@PathVariable long paymentId,@Valid @RequestBody CustomerRefundService.Record input,
                                        Principal actor){
        return refunds.record(paymentId,input,actor.getName());
    }
    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail error(ResponseStatusException e){
        return ProblemDetail.forStatusAndDetail(e.getStatusCode(),e.getReason()==null?"Refund operation failed.":e.getReason());
    }
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    ProblemDetail conflict(){
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"This transfer reference is already recorded.");
    }
}
