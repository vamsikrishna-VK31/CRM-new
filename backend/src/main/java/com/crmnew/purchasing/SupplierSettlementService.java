package com.crmnew.purchasing;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class SupplierSettlementService {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final int DEFAULT_SIZE = 25;
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/-]{0,79}");

    public enum Type { PAYMENT, REFUND }
    public record Input(@NotBlank @Size(max = 80) String reference, @NotNull Type type,
        @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount) {}
    public record OrderSummary(long orderId, String reference, String vendor, String status, long vendorId) {}
    public record BatchAllocation(@NotNull @Positive Long orderId,
        @JsonFormat(shape=JsonFormat.Shape.STRING)
        @NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount) {}
    public record BatchInput(@NotBlank @Size(max=80) String reference,
        @NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount,
        @NotNull @Size(min=2,max=25) List<@NotNull @Valid BatchAllocation> allocations) {}
    public record BatchView(String reference, long vendorId, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount, List<BatchAllocation> allocations,
                            Instant recordedAt, String actor) {}
    public record Entry(long id, String reference, Type type, BigDecimal amount, Instant recordedAt, String actor, boolean partOfBatch) {}
    public record Snapshot(long orderId, BigDecimal receivedCost, BigDecimal returnedCost, BigDecimal netGoodsCost,
                           BigDecimal paidAmount, BigDecimal refundedAmount, BigDecimal outstandingAmount,
                           BigDecimal supplierCredit, List<Entry> entries, int entryPage, int entrySize,
                           long totalEntries) {}

    private record Balance(BigDecimal received, BigDecimal returned, BigDecimal net, BigDecimal paid,
                           BigDecimal refunded, BigDecimal difference) {
        BigDecimal outstanding() { return difference.max(ZERO); }
        BigDecimal credit() { return difference.negate().max(ZERO); }
    }

    private final PurchaseOrderRepository orders;
    private final PurchaseReceiptService receipts;
    private final PurchaseReturnService returns;
    private final SupplierSettlementRepository entries;
    private final SupplierCashEvents events;
    private final SupplierCashLedger cash;
    private final jakarta.persistence.EntityManager db;

    SupplierSettlementService(PurchaseOrderRepository orders, PurchaseReceiptService receipts,
                              PurchaseReturnService returns, SupplierSettlementRepository entries,
                              SupplierCashEvents events,SupplierCashLedger cash,jakarta.persistence.EntityManager db) {
        this.orders = orders;
        this.receipts = receipts;
        this.returns = returns;
        this.entries = entries;
        this.events = events;
        this.cash = cash;
        this.db = db;
    }

    public Page<OrderSummary> orders(int page, int size) {
        return orders.findByStatusIn(List.of(PurchaseOrder.Status.PARTIAL, PurchaseOrder.Status.RECEIVED), page(page, size))
            .map(order -> new OrderSummary(order.id, order.reference, order.vendor.name, order.status.name(), vendorId(order)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot get(long orderId, int page, int size) {
        var history = page(page, size);
        var order = orders.findById(orderId).orElseThrow(SupplierSettlementService::missing);
        return snapshot(order, balance(order), history);
    }

    @Transactional
    public Snapshot record(long orderId, Input input, String actor) {
        String reference = reference(input.reference(), "Enter a valid payment or refund reference");
        if (input.type() == null) throw failure(HttpStatus.BAD_REQUEST,"A settlement type is required");
        var amount = money(input.amount(),false);

        // Match receipt/return locking so cash can never be booked against a changing balance.
        var order = orders.lockById(orderId).orElseThrow(SupplierSettlementService::missing);
        var history = page(0, DEFAULT_SIZE);
        var existing = entries.findByReference(reference);
        if (existing.isPresent()) {
            var saved = existing.get();
            if (saved.orderId != orderId || saved.type != input.type() || saved.amount.compareTo(amount) != 0)
                throw conflict("This settlement reference belongs to another request");
            return snapshot(order, balance(order), history);
        }

        var before = balance(order);
        var cap = input.type() == Type.PAYMENT ? before.outstanding() : before.credit();
        if (amount.compareTo(cap) > 0)
            throw conflict(input.type() == Type.PAYMENT ? "Payment exceeds the outstanding amount"
                : "Refund exceeds available supplier credit");
        if (events.existsById(reference)) throw conflict("This settlement reference belongs to another request");
        var row = new SupplierSettlementEntry();
        row.orderId = orderId;
        row.reference = reference;
        row.type = input.type();
        row.amount = amount;
        row.actor = actor;
        row.recordedAt = now();
        cash.reserve(reference,SupplierCashEvent.Kind.valueOf(row.type.name()),amount,row.recordedAt,actor);
        try {
            entries.saveAndFlush(row);
        } catch (DataIntegrityViolationException ex) {
            // Different purchase orders do not share a lock, but references are globally unique.
            throw conflict("This settlement reference belongs to another request");
        }
        return snapshot(order, balance(order), history);
    }

    @Transactional
    public BatchView recordBatch(BatchInput input,String actor) {
        String reference = reference(input.reference(),"Enter the external payment reference");
        var amount = money(input.amount(),false);
        if (input.allocations() == null || input.allocations().size() < 2 || input.allocations().size() > 25)
            throw failure(HttpStatus.BAD_REQUEST,"Allocate the payment to 2–25 distinct purchase orders");
        var allocations = new TreeMap<Long,BigDecimal>();
        for (var a : input.allocations()) {
            if (a == null || a.orderId() == null || a.orderId() <= 0
                    || allocations.putIfAbsent(a.orderId(),money(a.amount(),false)) != null)
                throw failure(HttpStatus.BAD_REQUEST,"Allocation order IDs must be positive and distinct");
        }
        if (allocations.values().stream().reduce(ZERO, BigDecimal::add).compareTo(amount) != 0)
            throw failure(HttpStatus.BAD_REQUEST,"The allocations must equal the external payment amount");

        // Deterministic lock ordering serializes both single- and multi-order payments with receipts and returns.
        var locked = allocations.keySet().stream().map(id -> orders.lockById(id).orElseThrow(SupplierSettlementService::missing)).toList();
        long vendor = vendorId(locked.getFirst());
        if (locked.stream().anyMatch(order -> vendorId(order) != vendor))
            throw conflict("A payment batch can cover orders for only one supplier");

        var priorEvent = events.findById(reference);
        if (priorEvent.isPresent()) {
            var event = priorEvent.get();
            if (event.kind != SupplierCashEvent.Kind.BATCH || event.amount.compareTo(amount) != 0)
                throw conflict("This settlement reference belongs to another request");
            var prior = entries.findByBatchReferenceOrderByOrderIdAsc(reference);
            if (prior.size() != allocations.size() || prior.stream().anyMatch(row ->
                    !allocations.containsKey(row.orderId) || row.amount.compareTo(allocations.get(row.orderId)) != 0))
                throw conflict("This settlement reference belongs to another allocation");
            return batchView(event,vendor,allocations);
        }
        // H2 installations migrated by Hibernate may have older orders without reference registry entries.
        if (entries.findByReference(reference).isPresent()) throw conflict("This settlement reference belongs to another request");
        for (var order : locked)
            if (allocations.get(order.id).compareTo(balance(order).outstanding()) > 0)
                throw conflict("Payment exceeds the outstanding amount for "+order.reference);
        var at=now();
        cash.reserve(reference,SupplierCashEvent.Kind.BATCH,amount,at,actor);
        var rows=allocations.entrySet().stream().map(allocation -> {
            var row=new SupplierSettlementEntry();
            row.orderId=allocation.getKey();
            // A generated internal line key cannot overlap an external reference.
            row.reference="BATCH:"+UUID.randomUUID();
            row.batchReference=reference;
            row.type=Type.PAYMENT;
            row.amount=allocation.getValue();
            row.actor=actor;
            row.recordedAt=at;
            return row;
        }).toList();
        entries.saveAllAndFlush(rows);
        var event=events.findById(reference).orElseThrow();
        return batchView(event,vendor,allocations);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BatchView batch(String rawReference) {
        var ref=reference(rawReference,"Enter a valid batch reference");
        var event=events.findById(ref).filter(row->row.kind==SupplierCashEvent.Kind.BATCH)
            .orElseThrow(()->failure(HttpStatus.NOT_FOUND,"Payment batch not found"));
        var allocations=new TreeMap<Long,BigDecimal>();
        entries.findByBatchReferenceOrderByOrderIdAsc(ref).forEach(row->allocations.put(row.orderId,row.amount));
        if (allocations.size() < 2 || allocations.values().stream().reduce(ZERO,BigDecimal::add).compareTo(event.amount)!=0)
            throw conflict("This batch has incomplete allocation evidence");
        var order=orders.findById(allocations.firstKey()).orElseThrow(SupplierSettlementService::missing);
        return batchView(event,vendorId(order),allocations);
    }

    private static BatchView batchView(SupplierCashEvent event,long vendor,Map<Long,BigDecimal> allocations) {
        return new BatchView(event.reference,vendor,event.amount,allocations.entrySet().stream()
            .map(entry -> new BatchAllocation(entry.getKey(),entry.getValue())).toList(),event.recordedAt,event.actor);
    }

    long vendorId(PurchaseOrder order) {
        return (Long)db.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(order.vendor);
    }

    static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }

    static String reference(String input,String message) {
        String normalized = input == null ? "" : input.strip();
        if (!REFERENCE.matcher(normalized).matches()) throw failure(HttpStatus.BAD_REQUEST,message);
        return normalized.toUpperCase(Locale.ROOT);
    }

    static BigDecimal money(BigDecimal input,boolean allowZero) {
        if (input == null || input.signum() < (allowZero ? 0 : 1) || input.scale() > 2
                || input.compareTo(new BigDecimal("99999999999999999.99")) > 0)
            throw failure(HttpStatus.BAD_REQUEST,"Enter a valid INR amount with at most two decimal places");
        return input.setScale(2);
    }

    BigDecimal netGoodsCost(PurchaseOrder order) { return balance(order).net(); }

    private Balance balance(PurchaseOrder order) {
        var received = receipts.receivedQuantities(order);
        var returned = returns.quantities(order.id);
        BigDecimal receivedCost = ZERO;
        BigDecimal returnedCost = ZERO;
        for (var line : order.lines) {
            receivedCost = receivedCost.add(line.unitCost.multiply(BigDecimal.valueOf(received.getOrDefault(line.productId, 0L))));
            returnedCost = returnedCost.add(line.unitCost.multiply(BigDecimal.valueOf(returned.getOrDefault(line.productId, 0L))));
        }
        BigDecimal paid = ZERO;
        BigDecimal refunded = ZERO;
        for (var total : entries.totals(order.id)) {
            if (total.getType() == Type.PAYMENT) paid = total.getAmount();
            else if (total.getType() == Type.REFUND) refunded = total.getAmount();
        }
        var net = receivedCost.subtract(returnedCost);
        return new Balance(receivedCost, returnedCost, net, paid, refunded, net.subtract(paid).add(refunded));
    }

    private Snapshot snapshot(PurchaseOrder order, Balance balance, Pageable page) {
        var history = entries.findByOrderId(order.id, page)
            .map(row -> new Entry(row.id, row.batchReference != null ? row.batchReference : row.reference,
                row.type, row.amount, row.recordedAt, row.actor,row.batchReference != null));
        return new Snapshot(order.id, balance.received(), balance.returned(), balance.net(), balance.paid(), balance.refunded(),
            balance.outstanding(), balance.credit(), history.getContent(), history.getNumber(), history.getSize(),
            history.getTotalElements());
    }

    static PageRequest page(int page, int size) {
        if (page < 0 || size < 1 || size > 100)
            throw failure(HttpStatus.BAD_REQUEST, "Invalid page");
        return PageRequest.of(page, size, Sort.by("id").descending());
    }

    static ResponseStatusException missing() { return failure(HttpStatus.NOT_FOUND, "Purchase order not found"); }
    static ResponseStatusException conflict(String message) { return failure(HttpStatus.CONFLICT, message); }
    static ResponseStatusException failure(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
