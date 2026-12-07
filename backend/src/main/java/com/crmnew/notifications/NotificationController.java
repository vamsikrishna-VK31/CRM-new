package com.crmnew.notifications;

import java.security.Principal;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/notifications")
class NotificationController {
    private final Notifications notifications;

    NotificationController(Notifications notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    ResponseEntity<Notifications.Inbox> inbox(Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(notifications.read(principal.getName()));
    }

    @PutMapping("/{key}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@PathVariable String key, Principal principal) {
        if (key.length() > 110 || !key.matches("(stock|task|invoice|workflow|custom)-[0-9]+(?:-[0-9]+){1,2}")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        try {
            notifications.markRead(principal.getName(), key);
        } catch (DataIntegrityViolationException conflict) {
            if (!notifications.isRead(principal.getName(), key)) throw conflict;
        }
    }
}
