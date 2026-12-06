package com.crmnew.reconciliation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/payment-sandbox")
class PaymentSandboxController {
    record Simulation(@NotNull UUID requestId, @NotNull PaymentSandboxRun.Scenario scenario) {}
    private final PaymentSandboxService sandbox;
    PaymentSandboxController(PaymentSandboxService sandbox) { this.sandbox=sandbox; }

    @GetMapping
    ResponseEntity<PaymentSandboxService.Workspace> workspace() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sandbox.workspace());
    }

    @PostMapping
    ResponseEntity<PaymentSandboxService.Run> simulate(@Valid @RequestBody Simulation input,Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(sandbox.simulate(input.requestId(),input.scenario(),actor.getName()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ProblemDetail> problem(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(ProblemDetail.forStatusAndDetail(error.getStatusCode(),error.getReason()));
    }
}
