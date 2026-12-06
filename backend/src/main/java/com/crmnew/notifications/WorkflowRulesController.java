package com.crmnew.notifications;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/notifications/rules")
class WorkflowRulesController {
    private final WorkflowRules rules;

    WorkflowRulesController(WorkflowRules rules) { this.rules = rules; }

    @GetMapping
    ResponseEntity<List<WorkflowRules.Rule>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rules.list());
    }

    @PutMapping("/{type}")
    ResponseEntity<WorkflowRules.Rule> change(@PathVariable WorkflowAlert.Type type,
            @Valid @RequestBody WorkflowRules.Change change, Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rules.change(type, change, actor.getName()));
    }
}
