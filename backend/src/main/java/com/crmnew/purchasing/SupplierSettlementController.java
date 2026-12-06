package com.crmnew.purchasing;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.http.ProblemDetail;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/supplier-settlements")
public class SupplierSettlementController {
    private final SupplierSettlementService settlements;
    private final SupplierDocumentsService documents;

    public SupplierSettlementController(SupplierSettlementService settlements,SupplierDocumentsService documents) {
        this.settlements = settlements;
        this.documents = documents;
    }

    @GetMapping
    Page<SupplierSettlementService.OrderSummary> orders(@RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "25") int size) {
        return settlements.orders(page, size);
    }

    @GetMapping("/{orderId}")
    SupplierSettlementService.Snapshot detail(@PathVariable long orderId, @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "25") int size) {
        return settlements.get(orderId, page, size);
    }

    @PostMapping("/{orderId}")
    SupplierSettlementService.Snapshot record(@PathVariable long orderId,
                                               @Valid @RequestBody SupplierSettlementService.Input input,
                                               Principal actor) {
        return settlements.record(orderId, input, actor.getName());
    }

    @GetMapping("/batches")
    SupplierSettlementService.BatchView findBatch(@RequestParam String reference){
        return settlements.batch(reference);
    }

    @PostMapping("/batches")
    SupplierSettlementService.BatchView batch(@Valid @RequestBody SupplierSettlementService.BatchInput input,Principal actor){
        return settlements.recordBatch(input,actor.getName());
    }

    @GetMapping("/{orderId}/supplier-invoices")
    Page<SupplierDocumentsService.InvoiceView> invoices(@PathVariable long orderId,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size) {
        return documents.invoices(orderId,page,size);
    }

    @PostMapping("/{orderId}/supplier-invoices")
    SupplierDocumentsService.InvoiceView invoice(@PathVariable long orderId,
        @Valid @RequestBody SupplierDocumentsService.InvoiceInput input,Principal actor) {
        return documents.invoice(orderId,input,actor.getName());
    }

    @GetMapping("/debit-matches")
    Page<SupplierDocumentsService.DebitView> matches(@RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="25") int size) {
        return documents.debitMatches(page,size);
    }

    @PostMapping("/debit-matches")
    SupplierDocumentsService.DebitView match(@Valid @RequestBody SupplierDocumentsService.DebitInput input,Principal actor) {
        return documents.match(input,actor.getName());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail settlementError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(),
            error.getReason()==null ? "Could not complete the supplier settlement operation" : error.getReason());
    }
}
