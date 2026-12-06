package com.crmnew.expenses;
import jakarta.validation.Valid;
import java.security.Principal;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/expenses")
public class ExpenseController {
 private final ExpenseService service;
 public ExpenseController(ExpenseService service){this.service=service;}
 @GetMapping public Page<Expense> list(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.list(page,size);}
 @GetMapping("/summary") public Map<String,BigDecimal> summary(){return service.summary();}
 @PostMapping @ResponseStatus(HttpStatus.CREATED) public Expense create(@Valid @RequestBody ExpenseService.Input input,Principal principal){return service.create(input,principal.getName());}
}
