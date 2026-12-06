package com.crmnew.purchasing;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class PurchaseController {
    private final PurchaseService purchases;
    private final PurchaseReturnService returns;
    private final PurchaseReceiptService receipts;

    public PurchaseController(PurchaseService purchases, PurchaseReturnService returns, PurchaseReceiptService receipts) {
        this.purchases = purchases;
        this.returns = returns;
        this.receipts = receipts;
    }

    @GetMapping("/vendors")
    Page<PurchaseService.VendorView> vendors(@RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "25") int size) {
        return purchases.vendors(page, size);
    }

    @PostMapping("/vendors")
    @ResponseStatus(HttpStatus.CREATED)
    PurchaseService.VendorView createVendor(@Valid @RequestBody PurchaseService.VendorInput input) {
        return purchases.createVendor(input);
    }

    @GetMapping("/purchases")
    Page<PurchaseService.OrderSummary> orders(@RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "25") int size) {
        return purchases.orders(page, size);
    }

    @GetMapping("/purchases/{id}")
    PurchaseService.OrderDetail detail(@PathVariable long id) { return purchases.detail(id); }

    @PostMapping("/purchases")
    @ResponseStatus(HttpStatus.CREATED)
    PurchaseService.OrderDetail draft(@Valid @RequestBody PurchaseService.OrderInput input, Principal actor) {
        return purchases.draft(input, actor.getName());
    }

    @PostMapping("/purchases/{id}/order")
    PurchaseService.OrderDetail order(@PathVariable long id) { return purchases.order(id); }

    @GetMapping("/purchases/{id}/return-options/{productId}")
    Page<PurchaseReturnService.Option> returnOptions(@PathVariable long id,@PathVariable long productId,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return returns.options(id,productId,page,size);
    }

    @GetMapping("/purchases/{id}/returns")
    Page<PurchaseReturnService.ReturnView> returns(@PathVariable long id,
        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return returns.list(id, page, size);
    }

    // A replay returns the same immutable record, so use 200 for both initial and replay responses.
    @PostMapping("/purchases/{id}/returns")
    PurchaseReturnService.ReturnView recordReturn(@PathVariable long id,
            @Valid @RequestBody PurchaseReturnService.ReturnInput input, Principal actor) {
        return returns.post(id, input, actor.getName());
    }

    @GetMapping("/purchases/{id}/receipts")
    Page<PurchaseReceiptService.ReceiptView> receipts(@PathVariable long id,
        @RequestParam(defaultValue = "0") int page,@RequestParam(defaultValue = "25") int size) {
        return receipts.list(id,page,size);
    }

    @PostMapping("/purchases/{id}/receipts")
    PurchaseReceiptService.ReceiptView recordReceipt(@PathVariable long id,
        @Valid @RequestBody PurchaseReceiptService.Input input,Principal actor) {
        return receipts.receive(id,input,actor.getName());
    }

    @PostMapping("/purchases/{id}/receive")
    PurchaseService.OrderDetail receive(@PathVariable long id, Principal actor) {
        return purchases.receive(id, actor.getName());
    }
}
