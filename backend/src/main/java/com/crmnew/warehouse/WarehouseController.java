package com.crmnew.warehouse;

import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/warehouses")
public class WarehouseController {
    private final WarehouseService warehouse;

    public WarehouseController(WarehouseService warehouse) { this.warehouse = warehouse; }

    @GetMapping
    Page<WarehouseService.WarehouseView> list(@RequestParam(defaultValue = "all") String status,
        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return warehouse.list(status, page, size);
    }
    @GetMapping("/unregistered")
    Page<String> unregistered(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return warehouse.unregistered(page, size);
    }
    @GetMapping("/balances")
    WarehouseService.Balances balances(@RequestParam String code, @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "25") int size) {
        return warehouse.balances(code, page, size);
    }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    WarehouseService.WarehouseView create(@Valid @RequestBody WarehouseService.WarehouseInput input) {
        return warehouse.create(input);
    }
    @PutMapping
    WarehouseService.WarehouseView update(@Valid @RequestBody WarehouseService.WarehouseInput input) {
        return warehouse.update(input);
    }
}
