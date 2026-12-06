package com.crmnew.purchasing;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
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
    public record OrderSummary(long orderId, String reference, String vendor, String status) {}
    public record Entry(long id, String reference, Type type, BigDecimal amount, Instant recordedAt, String actor) {}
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

    SupplierSettlementService(PurchaseOrderRepository orders, PurchaseReceiptService receipts,
                              PurchaseReturnService returns, SupplierSettlementRepository entries) {
        this.orders = orders;
        this.receipts = receipts;
        this.returns = returns;
        this.entries = entries;
    }

    public Page<OrderSummary> orders(int page, int size) {
        return orders.findByStatusIn(List.of(PurchaseOrder.Status.PARTIAL, PurchaseOrder.Status.RECEIVED), page(page, size))
            .map(order -> new OrderSummary(order.id, order.reference, order.vendor.name, order.status.name()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot get(long orderId, int page, int size) {
        var history = page(page, size);
        var order = orders.findById(orderId).orElseThrow(SupplierSettlementService::missing);
        return snapshot(order, balance(order), history);
    }

    @Transactional
    public Snapshot record(long orderId, Input input, String actor) {
        String reference = input.reference() == null ? "" : input.reference().strip();
        var amount = input.amount();
        if (!REFERENCE.matcher(reference).matches() || input.type() == null || amount == null ||
            amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(new BigDecimal("99999999999999999.99")) > 0)
            throw failure(HttpStatus.BAD_REQUEST, "A valid reference, entry type and positive amount with at most two decimal places are required");
        reference = reference.toUpperCase(Locale.ROOT);
        amount = amount.setScale(2);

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
        var row = new SupplierSettlementEntry();
        row.orderId = orderId;
        row.reference = reference;
        row.type = input.type();
        row.amount = amount;
        row.actor = actor;
        row.recordedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        try {
            entries.saveAndFlush(row);
        } catch (DataIntegrityViolationException ex) {
            // Different purchase orders do not share a lock, but references are globally unique.
            throw conflict("This settlement reference belongs to another request");
        }
        return snapshot(order, balance(order), history);
    }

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
            .map(row -> new Entry(row.id, row.reference, row.type, row.amount, row.recordedAt, row.actor));
        return new Snapshot(order.id, balance.received(), balance.returned(), balance.net(), balance.paid(), balance.refunded(),
            balance.outstanding(), balance.credit(), history.getContent(), history.getNumber(), history.getSize(),
            history.getTotalElements());
    }

    private static PageRequest page(int page, int size) {
        if (page < 0 || size < 1 || size > 100)
            throw failure(HttpStatus.BAD_REQUEST, "Invalid page");
        return PageRequest.of(page, size, Sort.by("id").descending());
    }

    private static ResponseStatusException missing() { return failure(HttpStatus.NOT_FOUND, "Purchase order not found"); }
    private static ResponseStatusException conflict(String message) { return failure(HttpStatus.CONFLICT, message); }
    private static ResponseStatusException failure(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
