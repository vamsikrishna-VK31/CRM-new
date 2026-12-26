package com.crmnew.sales;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import com.crmnew.reports.ReportFiles;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api")
public class SaleController {
 private final SaleService service;
 public SaleController(SaleService service){this.service=service;}
 @GetMapping(value="/sales",params="customerId") public Page<Sale> purchases(@RequestParam long customerId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.purchases(customerId,page,size);}
 @PostMapping(value="/sales",params="basket=true") @ResponseStatus(HttpStatus.CREATED)
 public List<Sale> checkout(@Valid @RequestBody SaleService.Basket basket,Principal p){return service.checkout(basket,p.getName());}
 @GetMapping("/sales") public Page<Sale> sales(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.list(page,size);}
 @GetMapping("/sales/allocation-options/{productId}")
 public SaleService.DirectOptions directOptions(@PathVariable long productId,@RequestParam String warehouse,
       @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
  return service.directOptions(productId,warehouse,page,size);
 }
 @PostMapping("/sales") @ResponseStatus(HttpStatus.CREATED) public Sale post(@Valid @RequestBody SaleService.SaleInput i,Principal p){return service.post(i,p.getName());}
 @PostMapping("/sales/{id}/payments") @ResponseStatus(HttpStatus.CREATED) public Payment pay(@PathVariable long id,@Valid @RequestBody SaleService.PaymentInput i,Principal p){return service.pay(id,i,p.getName());}
 @GetMapping("/payments") public Page<Payment> payments(@RequestParam(required=false) Long saleId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.payments(saleId,page,size);}
 @GetMapping(value="/payments/{id}/receipt", produces=MediaType.APPLICATION_PDF_VALUE)
 public ResponseEntity<byte[]> cashReceipt(@PathVariable long id){
  var receipt=service.cashReceipt(id);
  String document="cash-receipt-"+receipt.id();
  String localTime=receipt.recordedAt().atZone(ZoneId.of("Asia/Kolkata"))
      .format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss"));
  byte[] pdf=ReportFiles.documentPdf("Cash receipt #"+receipt.id(),
      "Acknowledges cash recorded as received. Not an invoice, tax document, or proof of any later refund.",
      List.of("Receipt reference: "+receipt.reference(),"Recorded on (IST): "+localTime,
          "Cash received: INR "+receipt.amount().toPlainString(),"Customer ID: "+receipt.customerId(),
          "Posted sale: "+receipt.saleReference()+" (#"+receipt.saleId()+")"));
  return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
      .contentType(MediaType.APPLICATION_PDF)
      .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(document+".pdf").build().toString())
      .body(pdf);
 }
 @ExceptionHandler(ResponseStatusException.class)
 ProblemDetail businessError(ResponseStatusException error){
  return ProblemDetail.forStatusAndDetail(error.getStatusCode(),error.getReason()==null?"Unable to record this transaction.":error.getReason());
 }
 @ExceptionHandler(DataIntegrityViolationException.class)
 ProblemDetail duplicate(){
  return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"This transaction conflicts with an existing reference or record.");
 }
}
