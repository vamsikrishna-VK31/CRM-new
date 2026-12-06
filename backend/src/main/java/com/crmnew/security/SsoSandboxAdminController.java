package com.crmnew.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/sso-sandbox/links")
class SsoSandboxAdminController {
    record Link(@NotNull @Positive Long accountId, @NotNull @Pattern(regexp=SsoSandbox.SUBJECT) String subject) {}

    private final SsoSandbox sso;
    SsoSandboxAdminController(SsoSandbox sso) { this.sso = sso; }

    @PostMapping
    ResponseEntity<Void> link(@Valid @RequestBody Link input, Principal actor) {
        sso.link(input.accountId(), input.subject(), actor.getName());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping("/{accountId}")
    ResponseEntity<Void> unlink(@PathVariable long accountId, Principal actor) {
        sso.unlink(accountId, actor.getName());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Void> conflict() {
        return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).build();
    }
}
