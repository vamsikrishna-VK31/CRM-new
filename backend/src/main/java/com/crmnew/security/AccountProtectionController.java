package com.crmnew.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AccountProtectionController {
    private final AccountProtectionService service;
    private final LoginThrottle throttle;

    AccountProtectionController(AccountProtectionService service,LoginThrottle throttle){
        this.service=service;this.throttle=throttle;
    }

    @PostMapping("/api/admin/accounts/{id}/password-recovery")
    ResponseEntity<AccountProtectionService.ResetCode> issue(@PathVariable long id,
            @Valid @RequestBody AccountProtectionService.ResetIssue input,Principal actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.issue(id,input,actor.getName()));
    }

    @PostMapping("/api/auth/password-recovery")
    ResponseEntity<Void> reset(@Valid @RequestBody AccountProtectionService.ResetRequest input,HttpServletRequest request,
            @RequestHeader(name="X-CRM-Session-Request",required=false) String marker){
        if(!"1".equals(marker))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        throttle.record(request.getRemoteAddr());
        service.reset(input);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/api/auth/authenticator")
    ResponseEntity<AccountProtectionService.FactorStatus> status(Principal actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.status(actor.getName()));
    }

    @PostMapping("/api/auth/authenticator/setup")
    ResponseEntity<AccountProtectionService.Enrollment> start(@Valid @RequestBody AccountProtectionService.Password input,
            HttpServletRequest request,Principal actor){
        throttle.record(request.getRemoteAddr());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.begin(actor.getName(),input));
    }

    @PostMapping("/api/auth/authenticator/confirm")
    ResponseEntity<Void> confirm(@Valid @RequestBody AccountProtectionService.Confirmation input,
            HttpServletRequest request,Principal actor){
        throttle.record(request.getRemoteAddr());
        service.confirm(actor.getName(),input);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/api/auth/authenticator/disable")
    ResponseEntity<Void> disable(@Valid @RequestBody AccountProtectionService.Confirmation input,
            HttpServletRequest request,Principal actor){
        throttle.record(request.getRemoteAddr());
        service.disable(actor.getName(),input);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
