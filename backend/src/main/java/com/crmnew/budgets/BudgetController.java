package com.crmnew.budgets;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/budgets")
class BudgetController {
    private final Budgets budgets;
    BudgetController(Budgets budgets) { this.budgets=budgets; }

    @GetMapping
    ResponseEntity<Budgets.Monthly> monthly(@RequestParam(required=false) String month) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(budgets.monthly(month));
    }

    @PostMapping
    ResponseEntity<Budgets.Plan> create(@Valid @RequestBody Budgets.Create input) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(budgets.create(input));
    }

    @PutMapping("/{id}")
    ResponseEntity<Budgets.Plan> update(@PathVariable long id,@Valid @RequestBody Budgets.Update input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(budgets.update(id,input));
    }
}
