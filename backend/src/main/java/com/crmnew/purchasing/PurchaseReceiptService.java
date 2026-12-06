package com.crmnew.purchasing;

import com.crmnew.catalog.CatalogService;
import com.crmnew.catalog.Product;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.tracking.StockTrackingService;
import com.crmnew.warehouse.WarehouseService;
import org.hibernate.Hibernate;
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
    private static final int MAX_ALLOCATIONS_PER_LINE=100, MAX_ALLOCATIONS_PER_RECEIPT=300;
    public record AllocationInput(@NotNull @Positive Long identityId,@Positive @Max(1_000_000L) long quantity) {}
    public record LineInput(@NotNull @Positive Long productId,@Positive @Max(1_000_000L) long quantity,
                            @Size(max=MAX_ALLOCATIONS_PER_LINE) List<@NotNull @Valid AllocationInput> allocations) {
        public LineInput(Long productId,long quantity){this(productId,quantity,List.of());}
    }
    private record Requested(long quantity,Map<Long,Long> allocations) {}
    public record AllocationView(long identityId,long quantity,long movementId) {}
    public record Input(@NotBlank @Size(max = 80) String reference,
                        @NotEmpty @Size(max = 50) List<@NotNull @Valid LineInput> lines) {}
    public record LineView(long productId,String sku,String product,long quantity,Long movementId,List<AllocationView> allocations) {}
    public record ReceiptView(Long id,String reference,boolean legacy,Instant receivedAt,String receivedBy,List<LineView> lines) {}

    private final PurchaseOrderRepository orders;
    private final PurchaseReceiptRepository receipts;
    private final PurchaseReceiptLineRepository lines;
    private final CatalogService catalog;
    private final ProductRepository products;
    private final StockTrackingService tracking;
    private final WarehouseService warehouses;

    PurchaseReceiptService(PurchaseOrderRepository orders, PurchaseReceiptRepository receipts,
                           PurchaseReceiptLineRepository lines, CatalogService catalog, ProductRepository products, StockTrackingService tracking, WarehouseService warehouses) {
        this.orders=orders; this.receipts=receipts; this.lines=lines; this.catalog=catalog; this.products=products; this.tracking=tracking; this.warehouses=warehouses;
    }

    public Page<ReceiptView> list(long id,int page,int size) {
        if (page < 0 || size < 1 || size > 100) throw error(HttpStatus.BAD_REQUEST,"Invalid page");
        var order=orders.findById(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND,"Purchase order not found"));
        var result=receipts.findByOrderId(id,PageRequest.of(page,size,Sort.by("id").descending()));
        if (result.getTotalElements() == 0 && order.status == PurchaseOrder.Status.RECEIVED) {
            // No fake primary key or client receipt reference: this is the original full-receipt history.
            var legacy = new ReceiptView(null,null,true,order.receivedAt,order.receivedBy,order.lines.stream()
                .map(l -> new LineView(l.productId,l.sku,l.productName,l.quantity,null,List.of())).toList());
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
        Map<Long,Requested> requested=new TreeMap<>();
        int allocationCount=0;
        for (LineInput row:input.lines()) {
            var allocations=new TreeMap<Long,Long>();
            long sum=0;
            if(row.allocations()!=null){
                if(row.allocations().size()>MAX_ALLOCATIONS_PER_LINE)
                    throw error(HttpStatus.BAD_REQUEST,"Too many identities on this receipt line");
                for(var entry:row.allocations()){
                    if(entry==null || entry.identityId()==null || entry.identityId()<=0 || entry.quantity()<1
                            || entry.quantity()>1_000_000L || allocations.putIfAbsent(entry.identityId(),entry.quantity())!=null)
                        throw error(HttpStatus.BAD_REQUEST,"Enter positive quantities for distinct registered identities");
                    sum+=entry.quantity();
                }
            }
            allocationCount+=allocations.size();
            if(allocationCount>MAX_ALLOCATIONS_PER_RECEIPT)
                throw error(HttpStatus.BAD_REQUEST,"Too many identities on this receipt; split into partial receipts");
            if(!allocations.isEmpty() && sum!=row.quantity())
                throw error(HttpStatus.BAD_REQUEST,"Identity allocations must add up to the receipt line quantity");
            if(row.productId()==null || row.quantity()<1 || row.quantity()>1_000_000L ||
                    requested.putIfAbsent(row.productId(),new Requested(row.quantity(),allocations))!=null)
                throw error(HttpStatus.BAD_REQUEST,"Enter positive quantities for distinct purchase products");
        }
        if (requested.isEmpty()) throw error(HttpStatus.BAD_REQUEST,"Enter at least one receipt line");
        var existing = receipts.findByReference(reference);
        if (existing.isPresent()) {
            var saved=existing.get();
            var proxy=HibernateProxy.extractLazyInitializer(saved.order);
            var savedOrder=proxy==null?saved.order.id:(Long)proxy.getInternalIdentifier();
            Map<Long,Requested> movements=new HashMap<>();
            saved.lines.forEach(r -> {
                Map<Long,Long> allocations=new TreeMap<>();
                r.allocations.forEach(item->allocations.put(item.identityId,item.quantity));
                movements.put(r.productId,new Requested(r.quantity,allocations));
            });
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
        Map<Long,Requested> requested=new TreeMap<>();
        for (var original:order.lines) {
            long remaining=original.quantity-received.getOrDefault(original.productId,0L);
            if (remaining>0) requested.put(original.productId,new Requested(remaining,Map.of()));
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

    private ReceiptView apply(PurchaseOrder order,String reference,Map<Long,Requested> requested,String actor) {
        requireReceiptState(order);
        if (requested.isEmpty()) throw error(HttpStatus.CONFLICT,"No units are left to receive");
        Map<Long,Long> received=receivedQuantities(order);
        Map<Long,PurchaseLine> originals=new HashMap<>();
        order.lines.forEach(l -> originals.put(l.productId,l));
        // Lock in product-id order before validating policy and writing stock, including for bulk receipts.
        for (var r:requested.entrySet()) {
            var original=originals.get(r.getKey());
            if (original==null) throw error(HttpStatus.BAD_REQUEST,"Product is not on this purchase order");
            if (r.getValue().quantity() > original.quantity-received.getOrDefault(r.getKey(),0L))
                throw error(HttpStatus.CONFLICT,"Receipt exceeds remaining quantity for "+original.sku);
            Product product=Hibernate.unproxy(products.lockById(r.getKey()).orElseThrow(
                ()->error(HttpStatus.NOT_FOUND,"Product not found")),Product.class);
            boolean identified=product.trackingMode!=Product.TrackingMode.NONE;
            if(identified && r.getValue().allocations().isEmpty())
                throw error(HttpStatus.CONFLICT,"Registered lot or serial allocations required for "+original.sku);
            if(!identified && !r.getValue().allocations().isEmpty())
                throw error(HttpStatus.BAD_REQUEST,"Untracked receipt lines must not include identities");
            if(product.trackingMode==Product.TrackingMode.SERIAL
                    && r.getValue().allocations().values().stream().anyMatch(q->q!=1))
                throw error(HttpStatus.BAD_REQUEST,"Allocate exactly one unit per serial");
        }
        if(requested.values().stream().anyMatch(r->!r.allocations().isEmpty()))
            warehouses.requireActiveForReceipt(order.warehouse);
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
            var row=new PurchaseReceiptLine();
            row.receipt=receipt; row.original=original; row.productId=original.productId; row.sku=original.sku;
            row.productName=original.productName; row.quantity=r.getValue().quantity();
            if(r.getValue().allocations().isEmpty()){
                var move=catalog.move(new CatalogService.StockInput(original.productId,order.warehouse,row.quantity,
                    CatalogService.Direction.IN,"PURCHASE_RECEIPT:"+receipt.id),actor);
                row.movementId=move.id;
            } else {
                for(var allocation:r.getValue().allocations().entrySet()){
                    long id=allocation.getKey(),quantity=allocation.getValue();
                    long movement=tracking.receiveForProduct(original.productId,id,order.warehouse,quantity,
                        "PURCHASE_RECEIPT:"+receipt.id,actor);
                    var saved=new PurchaseReceiptAllocation();
                    saved.line=row;saved.identityId=id;saved.quantity=quantity;saved.movementId=movement;
                    row.allocations.add(saved);
                    if(row.movementId==null)row.movementId=movement;
                }
            }
            receipt.lines.add(lines.save(row));
        }
        boolean complete=order.lines.stream().allMatch(l ->
            received.getOrDefault(l.productId,0L)+requested.getOrDefault(l.productId,new Requested(0,Map.of())).quantity()==l.quantity);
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
            receipt.lines.stream().map(l -> new LineView(l.productId,l.sku,l.productName,l.quantity,l.movementId,
                l.allocations.stream().map(a->new AllocationView(a.identityId,a.quantity,a.movementId)).toList())).toList());
    }

    private static ResponseStatusException error(HttpStatus status,String reason) {
        return new ResponseStatusException(status,reason);
    }
}
