package com.crmnew.notifications;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/notifications/rules/custom")
class CustomWorkflowsController {
    private final CustomWorkflows service;
    CustomWorkflowsController(CustomWorkflows service) { this.service=service; }

    @GetMapping
    ResponseEntity<?> list() { return response(HttpStatus.OK,service.list()); }

    @PostMapping
    ResponseEntity<?> create(@Valid @RequestBody CustomWorkflows.Draft body, Principal actor) {
        try {
            return response(HttpStatus.CREATED,service.create(body,actor.getName()));
        } catch(DataIntegrityViolationException conflict) {
            // The unique, bounded slot protects the workspace-wide limit under concurrent creates.
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Another rule was created. Reload and retry.");
        }
    }

    @PutMapping("/{id}")
    ResponseEntity<?> update(@PathVariable @Positive long id,@Valid @RequestBody CustomWorkflows.Draft body,Principal actor) {
        return response(HttpStatus.OK,service.update(id,body,actor.getName()));
    }

    @GetMapping("/{id}/runs")
    ResponseEntity<?> runs(@PathVariable @Positive long id,
            @RequestParam(defaultValue="9223372036854775807") @Positive long before) {
        return response(HttpStatus.OK,service.history(id,before));
    }

    private static <T> ResponseEntity<T> response(HttpStatus status,T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
