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

    public PurchaseController(PurchaseService purchases) { this.purchases = purchases; }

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

    @PostMapping("/purchases/{id}/receive")
    PurchaseService.OrderDetail receive(@PathVariable long id, Principal actor) {
        return purchases.receive(id, actor.getName());
    }
}
