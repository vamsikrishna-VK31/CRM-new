package com.crmnew.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** The /api/admin/** security rule restricts every operation to the CRM super admin. */
@RestController
@RequestMapping("/api/admin/notification-sandbox")
class NotificationSandboxController {
    private final NotificationSandbox sandbox;

    NotificationSandboxController(NotificationSandbox sandbox) { this.sandbox = sandbox; }

    @GetMapping
    ResponseEntity<NotificationSandbox.Workspace> workspace() {
        return noStore(sandbox.workspace());
    }

    @PostMapping
    ResponseEntity<NotificationSandbox.Delivery> record(@RequestBody JsonNode input, Principal admin) {
        sandbox.requireEnabled();
        if (!(input.isObject() && input.size() == 3 && input.path("requestId").isTextual()
                && input.path("channel").isTextual() && input.path("scenario").isTextual())) {
            throw invalid();
        }
        var id = requestId(input.get("requestId").textValue());
        try {
            var notice = new NotificationSandbox.TestNotice(id,
                SandboxDelivery.Channel.valueOf(input.get("channel").textValue()),
                SandboxDelivery.Scenario.valueOf(input.get("scenario").textValue()));
            return noStore(sandbox.record(notice, admin.getName()));
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
    }

    @PostMapping("/{requestId}/retry")
    ResponseEntity<NotificationSandbox.Delivery> retry(@PathVariable String requestId, Principal admin) {
        sandbox.requireEnabled();
        return noStore(sandbox.retry(requestId(requestId), admin.getName()));
    }

    private static UUID requestId(String value) {
        try {
            var id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException malformed) {
            // The API gives a generic error rather than echoing submitted input.
        }
        throw invalid();
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "Supply only a UUID request ID, the test channel, and a supported synthetic scenario.");
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
