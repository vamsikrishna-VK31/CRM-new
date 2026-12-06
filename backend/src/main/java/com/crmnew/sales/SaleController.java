package com.crmnew.sales;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api")
public class SaleController {
 private final SaleService service;
 public SaleController(SaleService service){this.service=service;}
 @GetMapping("/sales") public Page<Sale> sales(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.list(page,size);}
 @GetMapping("/sales/allocation-options/{productId}")
 public SaleService.DirectOptions directOptions(@PathVariable long productId,@RequestParam String warehouse,
       @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
  return service.directOptions(productId,warehouse,page,size);
 }
 @PostMapping("/sales") @ResponseStatus(HttpStatus.CREATED) public Sale post(@Valid @RequestBody SaleService.SaleInput i,Principal p){return service.post(i,p.getName());}
 @PostMapping("/sales/{id}/payments") @ResponseStatus(HttpStatus.CREATED) public Payment pay(@PathVariable long id,@Valid @RequestBody SaleService.PaymentInput i,Principal p){return service.pay(id,i,p.getName());}
 @GetMapping("/payments") public Page<Payment> payments(@RequestParam(required=false) Long saleId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.payments(saleId,page,size);}
 @ExceptionHandler(ResponseStatusException.class)
 ProblemDetail businessError(ResponseStatusException error){
  return ProblemDetail.forStatusAndDetail(error.getStatusCode(),error.getReason()==null?"Unable to record this transaction.":error.getReason());
 }
 @ExceptionHandler(DataIntegrityViolationException.class)
 ProblemDetail duplicate(){
  return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"This transaction conflicts with an existing reference or record.");
 }
}
