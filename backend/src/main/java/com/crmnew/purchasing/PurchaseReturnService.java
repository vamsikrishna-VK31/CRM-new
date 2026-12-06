package com.crmnew.purchasing;

import com.crmnew.catalog.CatalogService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.hibernate.proxy.HibernateProxy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class PurchaseReturnService {
    public record ReturnLineInput(@NotNull @Positive Long productId, @Positive @Max(1_000_000L) long quantity) {}
    public record ReturnInput(@NotBlank @Size(max = 80) String reference, @NotBlank @Size(max = 500) String reason,
                              @NotEmpty @Size(max = 50) List<@NotNull @Valid ReturnLineInput> lines) {}
    public record ReturnedLine(long productId, String sku, String product, long quantity, BigDecimal unitCost) {}
    public record ReturnView(long id, String reference, String reason, BigDecimal subtotal, Instant recordedAt,
                             String recordedBy, List<ReturnedLine> lines) {}

    private final PurchaseOrderRepository orders;
    private final PurchaseReturnRepository returns;
    private final CatalogService catalog;
    private final PurchaseReceiptService receipts;

    PurchaseReturnService(PurchaseOrderRepository orders, PurchaseReturnRepository returns, CatalogService catalog, PurchaseReceiptService receipts) {
        this.orders = orders;
        this.returns = returns;
        this.catalog = catalog;
        this.receipts = receipts;
    }

    public Page<ReturnView> list(long orderId, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw error(HttpStatus.BAD_REQUEST, "Invalid page");
        if (!orders.existsById(orderId)) throw error(HttpStatus.NOT_FOUND, "Purchase order not found");
        return returns.findByOrderId(orderId, PageRequest.of(page, size, Sort.by("id").descending()))
            .map(PurchaseReturnService::view);
    }

    @Transactional
    public ReturnView post(long orderId, ReturnInput input, String actor) {
        PurchaseOrder order = orders.lockById(orderId)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Purchase order not found"));
        if (order.status != PurchaseOrder.Status.RECEIVED && order.status != PurchaseOrder.Status.PARTIAL) {
            throw error(HttpStatus.CONFLICT, "Only received purchases can be returned");
        }
        String reference = input.reference().trim().toUpperCase(Locale.ROOT);
        String reason = input.reason().trim();
        if (reference.length() > 80) throw error(HttpStatus.BAD_REQUEST, "Reference is too long");
        Map<Long, Long> requested = new TreeMap<>();
        for (ReturnLineInput line : input.lines()) {
            if (requested.putIfAbsent(line.productId(), line.quantity()) != null) {
                throw error(HttpStatus.BAD_REQUEST, "Combine quantities for the same product on one line");
            }
        }

        var previous = returns.findByReference(reference);
        if (previous.isPresent()) {
            PurchaseReturn saved = previous.get();
            Map<Long, Long> savedQuantities = new HashMap<>();
            saved.lines.forEach(line -> savedQuantities.put(line.productId, line.quantity));
            if (identifier(saved.order).equals(orderId) && saved.reason.equals(reason) && savedQuantities.equals(requested)) {
                return view(saved);
            }
            throw error(HttpStatus.CONFLICT, "That return reference is already assigned to a different request");
        }

        Map<Long, PurchaseLine> original = new HashMap<>();
        order.lines.forEach(line -> original.put(line.productId, line));
        Map<Long, Long> returned = quantities(orderId);
        Map<Long, Long> received = receipts.receivedQuantities(order);
        PurchaseReturn record = new PurchaseReturn();
        record.order = order;
        record.reference = reference;
        record.reason = reason;
        record.recordedAt = Instant.now();
        record.recordedBy = actor;
        record.subtotal = BigDecimal.ZERO.setScale(2);
        for (var entry : requested.entrySet()) {
            PurchaseLine line = original.get(entry.getKey());
            long quantity = entry.getValue();
            if (line == null) throw error(HttpStatus.BAD_REQUEST, "A selected product is not on this purchase order");
            if (quantity < 1) throw error(HttpStatus.BAD_REQUEST, "Return quantities must be positive");
            if (quantity > received.getOrDefault(line.productId,0L) - returned.getOrDefault(line.productId, 0L)) {
                throw error(HttpStatus.CONFLICT, "Return quantity exceeds received units remaining for " + line.sku);
            }
            PurchaseReturnLine row = new PurchaseReturnLine();
            row.returnRecord = record;
            row.purchaseLine = line;
            row.productId = line.productId;
            row.sku = line.sku;
            row.productName = line.productName;
            row.quantity = quantity;
            row.unitCost = line.unitCost;
            record.subtotal = record.subtotal.add(row.unitCost.multiply(BigDecimal.valueOf(quantity)));
            record.lines.add(row);
        }

        try {
            returns.saveAndFlush(record);
        } catch (DataIntegrityViolationException ex) {
            // Competing requests against different orders can share a reference. No ledger write has happened yet.
            throw error(HttpStatus.CONFLICT, "That return reference is already assigned to another request");
        }
        // TreeMap order means products are locked by ascending id, matching the existing receipt lock order.
        for (PurchaseReturnLine line : record.lines) {
            catalog.move(new CatalogService.StockInput(line.productId, order.warehouse, line.quantity,
                CatalogService.Direction.OUT, "PURCHASE_RETURN:" + record.id), actor);
        }
        return view(record);
    }

    Map<Long, Long> quantities(long id) {
        Map<Long, Long> result = new HashMap<>();
        returns.quantities(id).forEach(row -> result.put(row.getProductId(), row.getQuantity()));
        return result;
    }

    private static Long identifier(PurchaseOrder order) {
        var initializer = HibernateProxy.extractLazyInitializer(order);
        return initializer == null ? order.id : (Long) initializer.getInternalIdentifier();
    }

    private static ReturnView view(PurchaseReturn record) {
        return new ReturnView(record.id, record.reference, record.reason, record.subtotal, record.recordedAt, record.recordedBy,
            record.lines.stream().map(line -> new ReturnedLine(line.productId, line.sku, line.productName,
                line.quantity, line.unitCost)).toList());
    }

    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }
}
