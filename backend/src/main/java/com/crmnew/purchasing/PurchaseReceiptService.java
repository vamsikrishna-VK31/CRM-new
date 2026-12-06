package com.crmnew.purchasing;

import com.crmnew.catalog.CatalogService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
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
public class PurchaseReceiptService {
    private static final String SYSTEM_PREFIX = "CRM-REMAINING-";
    public record LineInput(@NotNull @Positive Long productId,@Positive @Max(1_000_000L) long quantity) {}
    public record Input(@NotBlank @Size(max = 80) String reference,
                        @NotEmpty @Size(max = 50) List<@NotNull @Valid LineInput> lines) {}
    public record LineView(long productId,String sku,String product,long quantity,Long movementId) {}
    public record ReceiptView(Long id,String reference,boolean legacy,Instant receivedAt,String receivedBy,List<LineView> lines) {}

    private final PurchaseOrderRepository orders;
    private final PurchaseReceiptRepository receipts;
    private final PurchaseReceiptLineRepository lines;
    private final CatalogService catalog;

    PurchaseReceiptService(PurchaseOrderRepository orders, PurchaseReceiptRepository receipts,
                           PurchaseReceiptLineRepository lines, CatalogService catalog) {
        this.orders=orders; this.receipts=receipts; this.lines=lines; this.catalog=catalog;
    }

    public Page<ReceiptView> list(long id,int page,int size) {
        if (page < 0 || size < 1 || size > 100) throw error(HttpStatus.BAD_REQUEST,"Invalid page");
        var order=orders.findById(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND,"Purchase order not found"));
        var result=receipts.findByOrderId(id,PageRequest.of(page,size,Sort.by("id").descending()));
        if (result.getTotalElements() == 0 && order.status == PurchaseOrder.Status.RECEIVED) {
            // No fake primary key or client receipt reference: this is the original full-receipt history.
            var legacy = new ReceiptView(null,null,true,order.receivedAt,order.receivedBy,order.lines.stream()
                .map(l -> new LineView(l.productId,l.sku,l.productName,l.quantity,null)).toList());
            return new PageImpl<>(page == 0 ? List.of(legacy) : List.of(),result.getPageable(),1);
        }
        return result.map(PurchaseReceiptService::view);
    }

    @Transactional
    public ReceiptView receive(long id,Input input,String actor) {
        var order = locked(id);
        String reference = input.reference().strip().toUpperCase(Locale.ROOT);
        if (reference.isBlank() || reference.length()>80 || reference.startsWith(SYSTEM_PREFIX))
            throw error(HttpStatus.BAD_REQUEST,"Invalid or reserved receipt reference");
        Map<Long,Long> requested=new TreeMap<>();
        for (LineInput row:input.lines()) {
            if (row.productId()==null || row.quantity()<1 || row.quantity()>1_000_000L ||
                requested.putIfAbsent(row.productId(),row.quantity())!=null) {
                throw error(HttpStatus.BAD_REQUEST,"Enter positive quantities for distinct purchase products");
            }
        }
        if (requested.isEmpty()) throw error(HttpStatus.BAD_REQUEST,"Enter at least one receipt line");
        var existing = receipts.findByReference(reference);
        if (existing.isPresent()) {
            var saved=existing.get();
            var proxy=HibernateProxy.extractLazyInitializer(saved.order);
            var savedOrder=proxy==null?saved.order.id:(Long)proxy.getInternalIdentifier();
            Map<Long,Long> movements=new HashMap<>();
            saved.lines.forEach(r -> movements.put(r.productId,r.quantity));
            if (Objects.equals(id,savedOrder) && movements.equals(requested)) return view(saved);
            throw error(HttpStatus.CONFLICT,"That receipt reference belongs to a different request");
        }
        return apply(order,reference,requested,actor);
    }

    @Transactional
    public PurchaseOrder receiveRemaining(long id,String actor) {
        var order=locked(id);
        requireReceiptState(order);
        var received=receivedQuantities(order);
        Map<Long,Long> requested=new TreeMap<>();
        for (var original:order.lines) {
            long remaining=original.quantity-received.getOrDefault(original.productId,0L);
            if (remaining>0) requested.put(original.productId,remaining);
        }
        apply(order,SYSTEM_PREFIX+id,requested,actor);
        return order;
    }

    Map<Long,Long> receivedQuantities(PurchaseOrder order) {
        if (order.status!=PurchaseOrder.Status.PARTIAL && order.status!=PurchaseOrder.Status.RECEIVED) return Map.of();
        Map<Long,Long> result=new HashMap<>();
        receipts.quantities(order.id).forEach(r -> result.put(r.getProductId(),r.getQuantity()));
        // Releases before V13 supported one full receipt only. Legacy returns already reference these ordered units.
        if (result.isEmpty() && order.status == PurchaseOrder.Status.RECEIVED)
            order.lines.forEach(l -> result.put(l.productId,l.quantity));
        return result;
    }

    private ReceiptView apply(PurchaseOrder order,String reference,Map<Long,Long> requested,String actor) {
        requireReceiptState(order);
        if (requested.isEmpty()) throw error(HttpStatus.CONFLICT,"No units are left to receive");
        Map<Long,Long> received=receivedQuantities(order);
        Map<Long,PurchaseLine> originals=new HashMap<>();
        order.lines.forEach(l -> originals.put(l.productId,l));
        for (var r:requested.entrySet()) {
            var original=originals.get(r.getKey());
            if (original==null) throw error(HttpStatus.BAD_REQUEST,"Product is not on this purchase order");
            if (r.getValue() > original.quantity-received.getOrDefault(r.getKey(),0L))
                throw error(HttpStatus.CONFLICT,"Receipt exceeds remaining quantity for "+original.sku);
        }
        var receipt=new PurchaseReceipt();
        receipt.order=order; receipt.reference=reference; receipt.receivedAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS); receipt.receivedBy=actor;
        try {
            receipts.saveAndFlush(receipt);
        } catch (DataIntegrityViolationException ex) {
            throw error(HttpStatus.CONFLICT,"That receipt reference belongs to a different request");
        }
        // Stable Product lock order for receipt transactions spanning multiple lines.
        for (var r:requested.entrySet()) {
            var original=originals.get(r.getKey());
            var move=catalog.move(new CatalogService.StockInput(original.productId,order.warehouse,r.getValue(),
                CatalogService.Direction.IN,"PURCHASE_RECEIPT:"+receipt.id),actor);
            var row=new PurchaseReceiptLine();
            row.receipt=receipt; row.original=original; row.productId=original.productId; row.sku=original.sku;
            row.productName=original.productName; row.quantity=r.getValue(); row.movementId=move.id;
            receipt.lines.add(lines.save(row));
        }
        boolean complete=order.lines.stream().allMatch(l ->
            received.getOrDefault(l.productId,0L)+requested.getOrDefault(l.productId,0L)==l.quantity);
        order.status=complete?PurchaseOrder.Status.RECEIVED:PurchaseOrder.Status.PARTIAL;
        if (complete) {
            order.receivedAt=receipt.receivedAt; order.receivedBy=actor;
        }
        return view(receipt);
    }

    private PurchaseOrder locked(long id) {
        return orders.lockById(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND,"Purchase order not found"));
    }

    private static void requireReceiptState(PurchaseOrder order) {
        if (order.status != PurchaseOrder.Status.ORDERED && order.status != PurchaseOrder.Status.PARTIAL)
            throw error(HttpStatus.CONFLICT,"Only ordered purchases with units remaining may be received");
    }

    private static ReceiptView view(PurchaseReceipt receipt) {
        return new ReceiptView(receipt.id,receipt.reference,false,receipt.receivedAt,receipt.receivedBy,
            receipt.lines.stream().map(l -> new LineView(l.productId,l.sku,l.productName,l.quantity,l.movementId)).toList());
    }

    private static ResponseStatusException error(HttpStatus status,String reason) {
        return new ResponseStatusException(status,reason);
    }
}
