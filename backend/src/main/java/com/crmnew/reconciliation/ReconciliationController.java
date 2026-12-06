package com.crmnew.reconciliation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/reconciliation")
class ReconciliationController {
    private final ReconciliationService service;
    record Match(@NotNull @Positive Long paymentId,@PositiveOrZero Long version) {}
    record Unmatch(@NotNull @PositiveOrZero Long version,@NotNull @Positive Long paymentId,
                   @NotBlank @Size(max=500) String reason) {}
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
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.match(id,match.paymentId(),match.version(),actor.getName()));
    }

    @PutMapping("/{id}/unmatch")
    ResponseEntity<ReconciliationService.Row> unmatch(@PathVariable long id,@Valid @RequestBody Unmatch input,Principal actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.unmatch(id,input.version(),input.paymentId(),input.reason(),actor.getName()));
    }
    @GetMapping("/{id}/history")
    ResponseEntity<ReconciliationService.History> history(@PathVariable long id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.history(id,page,size));
    }
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    ProblemDetail conflict(){
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"This credit or payment is already recorded or linked.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatusCode(),
                exception.getReason() == null ? "Reconciliation request failed" : exception.getReason());
    }
}
