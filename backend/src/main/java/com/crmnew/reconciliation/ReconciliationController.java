package com.crmnew.reconciliation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/reconciliation")
class ReconciliationController {
    private final ReconciliationService service;
    record Match(@NotNull @Positive Long paymentId) {}
    ReconciliationController(ReconciliationService service) { this.service = service; }

    @GetMapping
    ResponseEntity<ReconciliationService.Page> list(@RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "25") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(page, size));
    }

    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ReconciliationService.Imported> importCsv(@RequestParam("file") MultipartFile file, Principal actor) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.importFile(file, actor.getName()));
    }

    @PutMapping("/{id}/match")
    ResponseEntity<ReconciliationService.Row> match(@PathVariable long id, @Valid @RequestBody Match match, Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.match(id, match.paymentId, actor.getName()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatusCode(),
                exception.getReason() == null ? "Reconciliation request failed" : exception.getReason());
    }
}
