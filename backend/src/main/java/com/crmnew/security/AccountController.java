package com.crmnew.security;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/accounts")
class AccountController {
    private final AccountService accounts;
    AccountController(AccountService accounts) { this.accounts = accounts; }
    @GetMapping
    Page<AccountService.View> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return accounts.list(page, size);
    }
    @GetMapping("/audit")
    Page<AccountService.AuditView> audit(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return accounts.auditLog(page, size);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    AccountService.View create(@Valid @RequestBody AccountService.Create input, Principal principal) { return accounts.create(input, principal.getName()); }
    @PutMapping("/{id}")
    AccountService.View update(@PathVariable long id, @Valid @RequestBody AccountService.Update input, Principal principal) {
        return accounts.update(id, input, principal.getName());
    }
}
