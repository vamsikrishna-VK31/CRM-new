package com.crmnew.purchasing;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/supplier-settlements")
public class SupplierSettlementController {
    private final SupplierSettlementService settlements;

    public SupplierSettlementController(SupplierSettlementService settlements) {
        this.settlements = settlements;
    }

    @GetMapping
    Page<SupplierSettlementService.OrderSummary> orders(@RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "25") int size) {
        return settlements.orders(page, size);
    }

    @GetMapping("/{orderId}")
    SupplierSettlementService.Snapshot detail(@PathVariable long orderId, @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "25") int size) {
        return settlements.get(orderId, page, size);
    }

    @PostMapping("/{orderId}")
    SupplierSettlementService.Snapshot record(@PathVariable long orderId,
                                               @Valid @RequestBody SupplierSettlementService.Input input,
                                               Principal actor) {
        return settlements.record(orderId, input, actor.getName());
    }
}
