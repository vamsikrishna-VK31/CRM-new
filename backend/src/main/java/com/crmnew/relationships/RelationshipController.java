package com.crmnew.relationships;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.security.Principal;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class RelationshipController {
    record Convert(@NotNull @PositiveOrZero Long version) {}
    private final Relationships relationships;

    RelationshipController(Relationships relationships) {
        this.relationships = relationships;
    }

    @PostMapping("/leads/{id}/convert")
    ResponseEntity<Relationships.Conversion> convert(@PathVariable long id, @Valid @RequestBody Convert request,
                                                        Principal principal) {
        var result = relationships.convert(id, request.version(), principal.getName());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .cacheControl(CacheControl.noStore()).body(result);
    }

    @GetMapping("/customers/{id}/timeline")
    ResponseEntity<Relationships.Timeline> timeline(@PathVariable long id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(relationships.timeline(id, page, size));
    }
}
