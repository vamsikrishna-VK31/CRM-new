package com.crmnew.collections;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/collections")
public class CollectionsController {
    private final CollectionsService service;
    CollectionsController(CollectionsService service) { this.service = service; }

    @GetMapping
    ResponseEntity<CollectionsService.Page> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(defaultValue = "ALL") CollectionsService.Filter filter) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(page, size, filter));
    }

    @PutMapping("/{invoiceId}/follow-up")
    ResponseEntity<CollectionsService.FollowUp> save(@PathVariable long invoiceId,
            @Valid @RequestBody CollectionsService.Update update, Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.save(invoiceId, update, actor.getName()));
    }
}
