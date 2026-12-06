package com.crmnew.invoices;

import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;

@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {
    private final InvoiceService invoices;

    public InvoiceController(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @GetMapping
    public InvoiceService.InvoicePage list(@RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "25") int size,
                                           @RequestParam(defaultValue = "") String q,
                                           @RequestParam(defaultValue = "ALL") InvoiceService.BalanceFilter balance) {
        return invoices.list(page, size, q, balance);
    }

    @GetMapping("/{id}")
    public InvoiceService.InvoiceView get(@PathVariable long id) {
        return invoices.get(id);
    }

    @GetMapping(value = "/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> download(@PathVariable long id) {
        var document = invoices.document(id);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(InvoicePdf.filename(document.invoice())).build().toString())
                .body(InvoicePdf.render(document));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceService.InvoiceView issue(@Valid @RequestBody InvoiceService.IssueRequest request, Principal principal) {
        return invoices.issue(request, principal.getName());
    }

    @PostMapping("/consolidated")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceService.InvoiceView consolidate(@Valid @RequestBody InvoiceService.ConsolidatedRequest request, Principal principal) {
        return invoices.consolidate(request, principal.getName());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail businessFailure(ResponseStatusException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatusCode(),
                exception.getReason() == null ? "Unable to complete the invoice operation." : exception.getReason());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    public ProblemDetail badRequest() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Check the sale ID, due date (YYYY-MM-DD), balance filter, or page parameters.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail integrityConflict() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The invoice conflicts with an existing record. Refresh to see whether it was issued.");
    }
}
