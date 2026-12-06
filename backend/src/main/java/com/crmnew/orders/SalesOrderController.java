package com.crmnew.orders;

import jakarta.validation.Valid;
import com.crmnew.security.AccountRole;
import org.springframework.security.core.Authentication;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import java.security.Principal;
import java.util.Locale;

@RestController
@RequestMapping("/api/orders")
public class SalesOrderController {
    private final SalesOrderService service;
    public SalesOrderController(SalesOrderService service) { this.service = service; }

    @GetMapping
    public SalesOrderService.OrderPage list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.list(page, size);
    }
    @GetMapping("/{id}")
    public SalesOrderService.OrderDetail detail(@PathVariable long id) { return service.get(id); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SalesOrderService.OrderDetail quote(@Valid @RequestBody SalesOrderService.QuoteRequest request, Principal user) {
        return service.quote(request, user.getName());
    }

    @PutMapping("/{id}/quotation")
    public SalesOrderService.OrderDetail revise(@PathVariable long id,
          @Valid @RequestBody SalesOrderService.ReviseRequest request, Principal user) {
        return service.revise(id,request,user.getName());
    }
    @GetMapping("/{id}/revisions")
    public SalesOrderService.RevisionPage revisions(@PathVariable long id, @RequestParam(defaultValue="0") int page,
                                                   @RequestParam(defaultValue="10") int size) {
        return service.revisionHistory(id,page,size);
    }
    @GetMapping("/approval-policy")
    public SalesOrderService.PolicyView policy(){return service.approvalPolicy();}

    @PutMapping("/approval-policy")
    public SalesOrderService.PolicyView policy(@Valid @RequestBody SalesOrderService.PolicyInput input,Authentication user){
        return service.updateApprovalPolicy(input,user.getName(),role(user));
    }

    @GetMapping("/{id}/approval-review")
    public SalesOrderService.Review approvalReview(@PathVariable long id,Authentication user){
        return service.approvalReview(id,user.getName(),role(user));
    }

    @PostMapping("/{id}/approve")
    public SalesOrderService.OrderDetail approve(@PathVariable long id,
          @Valid @RequestBody SalesOrderService.ApprovalRequest request,Authentication user) {
        return service.approve(id,request,user.getName(),role(user));
    }

    private static AccountRole role(Authentication user){
        return java.util.Arrays.stream(AccountRole.values()).filter(r->user.getAuthorities().stream()
            .anyMatch(a->a.getAuthority().equals(r.authority())))
            .findFirst().orElse(null);
    }
    @GetMapping("/{id}/allocation-options/{lineId}")
    public SalesOrderService.AllocationPage allocations(@PathVariable long id,@PathVariable long lineId,
               @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return service.allocationOptions(id,lineId,page,size);
    }
    @GetMapping("/{id}/shipments")
    public SalesOrderService.ShipmentHistory shipments(@PathVariable long id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size){
        return service.shipmentHistory(id,page,size);
    }
    @PostMapping("/{id}/shipments")
    @ResponseStatus(HttpStatus.CREATED)
    public SalesOrderService.ShipmentView ship(@PathVariable long id,
            @Valid @RequestBody SalesOrderService.ShipmentInput input,Principal user){
        return service.ship(id,input,user.getName());
    }
    @PostMapping("/{id}/close-remainder")
    public SalesOrderService.OrderDetail closeRemainder(@PathVariable long id,
            @Valid @RequestBody SalesOrderService.CloseInput input,Authentication user){
        return service.closeRemainder(id,input,user.getName(),role(user));
    }
    @PostMapping("/{id}/deliver")
    public SalesOrderService.OrderDetail deliver(@PathVariable long id,
            @Valid @RequestBody(required=false) SalesOrderService.DeliveryRequest request,Principal user){
        return service.deliverOrder(id,request,user.getName());
    }
    @PostMapping("/{id}/{action:order|cancel}")
    public SalesOrderService.OrderDetail transit(@PathVariable long id, @PathVariable String action, Principal user) {
        return service.transition(id, SalesOrderService.Action.valueOf(action.toUpperCase(Locale.ROOT)), user.getName());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail businessError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(),
                error.getReason() == null ? "Unable to complete the sales order operation." : error.getReason());
    }
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Check customer, warehouse, product, quantity or page details.");
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail conflict() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Order and posting records conflict. Refresh before retrying.");
    }
}
