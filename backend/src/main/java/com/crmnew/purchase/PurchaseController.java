package com.crmnew.purchase;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api")
public class PurchaseController {
 private final PurchaseService service;
 public PurchaseController(PurchaseService service){this.service=service;}
 @GetMapping("/vendors") public Page<Vendor> vendors(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.vendors(page,size);}
 @PostMapping("/vendors") @ResponseStatus(HttpStatus.CREATED) public Vendor vendor(@Valid @RequestBody PurchaseService.VendorInput i){return service.vendor(i);}
 @GetMapping("/purchases") public Page<Purchase> orders(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.orders(page,size);}
 @PostMapping("/purchases") @ResponseStatus(HttpStatus.CREATED) public Purchase order(@Valid @RequestBody PurchaseService.OrderInput i,Principal p){return service.order(i,p.getName());}
 @PostMapping("/purchases/{id}/receive") public Purchase receive(@PathVariable long id,Principal p){return service.receive(id,p.getName());}
 @PostMapping("/purchases/{id}/cancel") public Purchase cancel(@PathVariable long id){return service.cancel(id);}
 @PostMapping("/purchases/{id}/payments") @ResponseStatus(HttpStatus.CREATED) public VendorPayment pay(@PathVariable long id,@Valid @RequestBody PurchaseService.PayInput i,Principal p){return service.pay(id,i,p.getName());}
 @GetMapping("/vendor-payments") public Page<VendorPayment> payments(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.payments(page,size);}
}
