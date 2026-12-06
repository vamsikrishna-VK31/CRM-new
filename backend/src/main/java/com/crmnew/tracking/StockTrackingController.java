package com.crmnew.tracking;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/inventory/tracking")
class StockTrackingController {
    private final StockTrackingService tracking;
    StockTrackingController(StockTrackingService tracking) { this.tracking = tracking; }

    @PutMapping("/products/{productId}/mode")
    StockTrackingService.ProductState enable(@PathVariable long productId, @Valid @RequestBody StockTrackingService.ModeInput input) {
        return tracking.enable(productId, input);
    }

    @GetMapping("/products/{productId}/identities")
    Page<StockTrackingService.IdentityView> identities(@PathVariable long productId, @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "25") int size) {
        return tracking.identities(productId, page, size);
    }

    @PostMapping("/products/{productId}/identities")
    @ResponseStatus(HttpStatus.CREATED)
    StockTrackingService.IdentityView register(@PathVariable long productId, @Valid @RequestBody StockTrackingService.IdentityInput input, Principal actor) {
        return tracking.register(productId, input, actor.getName());
    }

    @GetMapping("/identities/{identityId}/movements")
    Page<StockTrackingService.TraceView> history(@PathVariable long identityId, @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "25") int size) {
        return tracking.history(identityId, page, size);
    }

    @PostMapping("/identities/{identityId}/movements")
    @ResponseStatus(HttpStatus.CREATED)
    List<StockTrackingService.TraceView> move(@PathVariable long identityId, @Valid @RequestBody StockTrackingService.MoveInput input, Principal actor) {
        return tracking.postManual(identityId, input, actor.getName());
    }

    @GetMapping("/identities/{identityId}/balance")
    StockTrackingService.IdentityQuantityView identityBalance(@PathVariable long identityId,@RequestParam String warehouse) {
        return tracking.identityBalance(identityId,warehouse);
    }
    @GetMapping("/identities/{identityId}/counts")
    Page<StockTrackingService.CountView> identityCounts(@PathVariable long identityId,@RequestParam(defaultValue="0") int page,
                                                       @RequestParam(defaultValue="25") int size) {
        return tracking.identityCounts(identityId,page,size);
    }
    @PostMapping("/identities/{identityId}/counts")
    StockTrackingService.CountView identityCount(@PathVariable long identityId,
                         @Valid @RequestBody StockTrackingService.CountInput input,Principal actor) {
        return tracking.recordIdentityCount(identityId,input,actor.getName());
    }
    @GetMapping("/products/{productId}/quarantine")
    Page<StockTrackingService.CustodyView> quarantined(@PathVariable long productId,@RequestParam(defaultValue="0") int page,
                                                      @RequestParam(defaultValue="25") int size) {
        return tracking.quarantined(productId,page,size);
    }

    @GetMapping("/products/{productId}/quarantine/disposals")
    Page<StockTrackingService.DisposalView> disposalHistory(@PathVariable long productId,@RequestParam(defaultValue="0") int page,
                                                               @RequestParam(defaultValue="25") int size){
        return tracking.disposalHistory(productId,page,size);
    }
    @PostMapping("/quarantine/{custodyId}/disposal")
    @ResponseStatus(HttpStatus.CREATED)
    StockTrackingService.DisposalView recordDisposal(@PathVariable long custodyId,
                        @Valid @RequestBody StockTrackingService.DisposalInput input,Principal actor){
        return tracking.recordDisposal(custodyId,input,actor.getName());
    }

    @GetMapping("/products/{productId}/balance")
    StockTrackingService.QuantityView balance(@PathVariable long productId, @RequestParam String warehouse) {
        return tracking.balance(productId, warehouse);
    }

    @GetMapping("/products/{productId}/counts")
    Page<StockTrackingService.CountView> counts(@PathVariable long productId, @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "25") int size) {
        return tracking.counts(productId, page, size);
    }

    @PostMapping("/products/{productId}/counts")
    StockTrackingService.CountView postCount(@PathVariable long productId, @Valid @RequestBody StockTrackingService.CountInput input, Principal actor) {
        return tracking.recordCount(productId, input, actor.getName());
    }
}
