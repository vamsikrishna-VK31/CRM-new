package com.crmnew.orders;

import jakarta.validation.Valid;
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
    @PostMapping("/{id}/approve")
    public SalesOrderService.OrderDetail approve(@PathVariable long id,
          @Valid @RequestBody SalesOrderService.ApprovalRequest request,Principal user) {
        return service.approve(id,request,user.getName());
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
