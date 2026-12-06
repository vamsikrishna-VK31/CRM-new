package com.crmnew.purchasing;

import com.crmnew.catalog.CatalogService;
import com.crmnew.catalog.Product;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.tracking.StockTrackingService;
import org.hibernate.Hibernate;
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
    public record AllocationInput(@NotNull @Positive Long receiptAllocationId, @Positive @Max(1_000_000L) long quantity) {}
    public record ReturnLineInput(@NotNull @Positive Long productId, @Positive @Max(1_000_000L) long quantity,
                                  @Size(max=100) List<@NotNull @Valid AllocationInput> allocations) {
        public ReturnLineInput(Long productId,long quantity){this(productId,quantity,List.of());}
    }
    public record ReturnInput(@NotBlank @Size(max = 80) String reference, @NotBlank @Size(max = 500) String reason,
                              @NotEmpty @Size(max = 50) List<@NotNull @Valid ReturnLineInput> lines) {}
    public record Trace(long receiptAllocationId,long identityId,String receiptReference,long originalMovementId,
                        long outboundMovementId,long quantity) {}
    public record ReturnedLine(long productId, String sku, String product, long quantity, BigDecimal unitCost,
                               List<Trace> allocations) {}
    public record Option(long receiptAllocationId,long identityId,String code,String receiptReference,
                         long remainingQuantity,long availableQuantity) {}
    public record ReturnView(long id, String reference, String reason, BigDecimal subtotal, Instant recordedAt,
                             String recordedBy, List<ReturnedLine> lines) {}

    private final PurchaseOrderRepository orders;
    private final PurchaseReturnRepository returns;
    private final CatalogService catalog;
    private final PurchaseReceiptService receipts;
    private final ProductRepository products;
    private final StockTrackingService tracking;
    private final SupplierReceiptAllocationSources sources;
    private final PurchaseReturnAllocations allocations;

    PurchaseReturnService(PurchaseOrderRepository orders, PurchaseReturnRepository returns, CatalogService catalog,
                          PurchaseReceiptService receipts, ProductRepository products, StockTrackingService tracking,
                          SupplierReceiptAllocationSources sources, PurchaseReturnAllocations allocations) {
        this.orders = orders;
        this.returns = returns;
        this.catalog = catalog;
        this.receipts = receipts;
        this.products=products; this.tracking=tracking; this.sources=sources; this.allocations=allocations;
    }

    public Page<ReturnView> list(long orderId, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw error(HttpStatus.BAD_REQUEST, "Invalid page");
        if (!orders.existsById(orderId)) throw error(HttpStatus.NOT_FOUND, "Purchase order not found");
        return returns.findByOrderId(orderId, PageRequest.of(page, size, Sort.by("id").descending()))
            .map(PurchaseReturnService::view);
    }

    Page<Option> options(long orderId,long productId,int page,int size){
        if(page<0||page>10000||size<1||size>100) throw error(HttpStatus.BAD_REQUEST,"Invalid page");
        var order=orders.findById(orderId).orElseThrow(()->error(HttpStatus.NOT_FOUND,"Purchase order not found"));
        if(order.lines.stream().noneMatch(line->line.productId==productId))
            throw error(HttpStatus.NOT_FOUND,"Product is not on the purchase order");
        return sources.options(orderId,productId,PageRequest.of(page,size)).map(x->new Option(
            x.getReceiptAllocationId(),x.getIdentityId(),x.getCode(),x.getReceiptReference(),
            x.getRemainingQuantity(),Math.max(0L,x.getAvailableQuantity())));
    }

    @Transactional
    public ReturnView post(long orderId, ReturnInput input, String actor) {
        PurchaseOrder order = orders.lockById(orderId)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Purchase order not found"));
        if (order.status != PurchaseOrder.Status.RECEIVED && order.status != PurchaseOrder.Status.PARTIAL) {
            throw error(HttpStatus.CONFLICT, "Only received purchases can be returned");
        }
        String reference = input.reference().strip().toUpperCase(Locale.ROOT);
        String reason = input.reason().trim();
        if (reference.isBlank()||reason.isBlank()||reference.length()>80||reference.codePoints().anyMatch(Character::isISOControl))
            throw error(HttpStatus.BAD_REQUEST, "A valid reference and reason are required");
        Map<Long, Long> requested = new TreeMap<>();
        Map<Long,Map<Long,Long>> requestedTraces=new TreeMap<>();
        Set<Long> sourceIds=new HashSet<>();
        for (ReturnLineInput line : input.lines()) {
            if (line.productId()==null||line.quantity()<1||line.quantity()>1_000_000L||
                requested.putIfAbsent(line.productId(), line.quantity()) != null) {
                throw error(HttpStatus.BAD_REQUEST, "Choose distinct products and positive return quantities");
            }
            if(line.allocations()==null||line.allocations().isEmpty())continue;
            var trace=new TreeMap<Long,Long>();
            for(var row:line.allocations()){
                if(row==null||row.receiptAllocationId()==null||row.receiptAllocationId()<1||
                    row.quantity()<1||row.quantity()>1_000_000L||!sourceIds.add(row.receiptAllocationId()))
                    throw error(HttpStatus.BAD_REQUEST,"Choose each original receipt allocation once and enter a valid quantity");
                trace.put(row.receiptAllocationId(),row.quantity());
            }
            if(trace.values().stream().mapToLong(Long::longValue).sum()!=line.quantity())
                throw error(HttpStatus.BAD_REQUEST,"Allocation quantities must match the return line quantity");
            requestedTraces.put(line.productId(),trace);
        }
        if(requested.isEmpty()||sourceIds.size()>300)
            throw error(HttpStatus.BAD_REQUEST,"Enter at least one product and at most 300 receipt allocations");

        var previous = returns.findByReference(reference);
        if (previous.isPresent()) {
            PurchaseReturn saved = previous.get();
            Map<Long, Long> savedQuantities = new HashMap<>();
            Map<Long,Map<Long,Long>> savedTraces=new HashMap<>();
            saved.lines.forEach(line->{
                savedQuantities.put(line.productId,line.quantity);
                if(!line.receipts.isEmpty()){
                    Map<Long,Long> traced=new HashMap<>();
                    line.receipts.forEach(a->traced.put(source(a).id,a.quantity));
                    savedTraces.put(line.productId,traced);
                }
            });
            if (identifier(saved.order).equals(orderId) && saved.reason.equals(reason) &&
                savedQuantities.equals(requested)&&savedTraces.equals(requestedTraces)) {
                return view(saved);
            }
            throw error(HttpStatus.CONFLICT, "That return reference is already assigned to a different request");
        }

        Map<Long, PurchaseLine> original = new HashMap<>();
        order.lines.forEach(line -> original.put(line.productId, line));
        Map<Long, Long> returned = quantities(orderId);
        Map<Long, Long> received = receipts.receivedQuantities(order);
        Map<Long,PurchaseReceiptAllocation> originals=new HashMap<>();
        Map<Long,Long> used=new HashMap<>();
        if(!sourceIds.isEmpty()){
            sources.findAllById(sourceIds).forEach(a->originals.put(a.id,a));
            allocations.used(sourceIds).forEach(a->used.put(a.getAllocationId(),a.getQuantity()));
        }

        PurchaseReturn record = new PurchaseReturn();
        record.order = order;
        record.reference = reference;
        record.reason = reason;
        record.recordedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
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
            Product product=Hibernate.unproxy(products.lockById(line.productId)
                .orElseThrow(()->error(HttpStatus.NOT_FOUND,"Purchase product was not found")),Product.class);
            var traces=requestedTraces.getOrDefault(line.productId,Map.of());
            if(traces.isEmpty() && product.trackingMode!=Product.TrackingMode.NONE)
                throw error(HttpStatus.CONFLICT,"Select the original receipt lot or serial before returning tracked stock");
            if(!traces.isEmpty() && product.trackingMode==Product.TrackingMode.NONE)
                throw error(HttpStatus.BAD_REQUEST,"Untracked products cannot have receipt allocations");
            for(var trace:traces.entrySet()){
                var receivedSource=originals.get(trace.getKey());
                if(receivedSource==null)throw error(HttpStatus.BAD_REQUEST,"Original receipt allocation was not found");
                var receiptLine=Hibernate.unproxy(receivedSource.line,PurchaseReceiptLine.class);
                var receipt=Hibernate.unproxy(receiptLine.receipt,PurchaseReceipt.class);
                if(!Objects.equals(identifier(receipt.order),orderId)||!Objects.equals(receiptLine.productId,line.productId))
                    throw error(HttpStatus.BAD_REQUEST,"Original receipt allocation must belong to this purchase and product");
                if(trace.getValue()>receivedSource.quantity-used.getOrDefault(trace.getKey(),0L))
                    throw error(HttpStatus.CONFLICT,"This original receipt allocation has too few units left to return");
                if(product.trackingMode==Product.TrackingMode.SERIAL && trace.getValue()!=1)
                    throw error(HttpStatus.BAD_REQUEST,"Each serial allocation must be one unit");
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
            var traced=requestedTraces.get(line.productId);
            if(traced==null){
                catalog.move(new CatalogService.StockInput(line.productId,order.warehouse,line.quantity,
                    CatalogService.Direction.OUT,"PURCHASE_RETURN:"+record.id),actor);
            }else{
                for(var selection:traced.entrySet()){
                    var saved=new PurchaseReturnAllocation();
                    saved.line=line;saved.receiptAllocation=originals.get(selection.getKey());saved.quantity=selection.getValue();
                    saved.movementId=tracking.returnToSupplier(line.productId,saved.receiptAllocation.identityId,order.warehouse,
                        saved.quantity,"SUPPLIER-RETURN:"+record.id+":"+selection.getKey(),actor);
                    line.receipts.add(allocations.save(saved));
                }
            }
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
                line.quantity, line.unitCost,line.receipts.stream().map(a->{
                    var original=source(a);
                    var lineSource=Hibernate.unproxy(original.line,PurchaseReceiptLine.class);
                    var receipt=Hibernate.unproxy(lineSource.receipt,PurchaseReceipt.class);
                    return new Trace(original.id,original.identityId,receipt.reference,original.movementId,a.movementId,a.quantity);
                }).toList())).toList());
    }

    private static PurchaseReceiptAllocation source(PurchaseReturnAllocation row){
        return Hibernate.unproxy(row.receiptAllocation,PurchaseReceiptAllocation.class);
    }

    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }
}
