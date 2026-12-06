package com.crmnew.tracking;

import com.crmnew.catalog.CatalogService;
import com.crmnew.catalog.Product;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.catalog.StockMovement;
import com.crmnew.catalog.StockMovementRepository;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.hibernate.Hibernate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class StockTrackingService {
    public enum Custody { QUARANTINED, DISCARDED }
    enum Operation { IN, OUT, TRANSFER }

    record ModeInput(@NotNull Product.TrackingMode mode) {}
    record IdentityInput(@NotBlank @Size(max = 80) String code, LocalDate expiryDate) {}
    record MoveInput(@NotNull Operation operation, @NotBlank @Size(max = 80) String warehouse,
                     @Size(max = 80) String toWarehouse, @Positive @Max(1_000_000_000L) long quantity,
                     @NotBlank @Size(max = 80) String reference) {}
    record CountInput(@NotBlank @Size(max = 80) String warehouse, @NotNull @PositiveOrZero Long expectedQuantity,
                      @NotNull @PositiveOrZero Long countedQuantity, @NotBlank @Size(max = 80) String reference,
                      @NotBlank @Size(max = 500) String reason,@PositiveOrZero Long reviewedTraceId) {
        CountInput(String warehouse,Long expected,Long counted,String reference,String reason) {
            this(warehouse,expected,counted,reference,reason,null);
        }
    }
    record ProductState(long productId, Product.TrackingMode mode) {}
    record IdentityView(long id, String code, LocalDate expiryDate, Instant registeredAt) {}
    public record TraceView(long ledgerId, String warehouse, long quantity, String reference, Instant recordedAt) {}
    public record AllocationOption(long identityId,String code,long availableQuantity,LocalDate expiryDate) {}
    public record IssueAllocation(long identityId,long quantity) {}
    public record IssuedAllocation(long identityId,String code,long quantity,long ledgerId) {}
    record DisposalInput(@NotBlank @Size(max=80) String reference,@NotBlank @Size(max=500) String reason) {}
    record DisposalView(long id,long custodyId,String reference,String reason,Instant recordedAt,String recordedBy) {}
    record CustodyView(long id,long salesReturnId,long productId,Long identityId,String warehouse,long quantity,Custody disposition) {}
    record QuantityView(String warehouse, long quantity) {}
    record IdentityQuantityView(String warehouse,long quantity,long reviewedTraceId) {}
    record CountView(long id, String warehouse, long expectedQuantity, long countedQuantity,
                     String reference, String reason, Long ledgerId, Instant recordedAt, String recordedBy) {}

    private final ProductRepository products;
    private final StockMovementRepository ledger;
    private final CatalogService catalog;
    private final StockIdentityRepository identities;
    private final StockTraceRepository trace;
    private final StockCountRepository counts;
    private final ReturnCustodyRepository custody;
    private final DirectSaleAllocationRepository directAllocations;
    private final ReturnCustodyDisposalRepository disposals;

    StockTrackingService(ProductRepository products, StockMovementRepository ledger, CatalogService catalog,
                         StockIdentityRepository identities, StockTraceRepository trace, StockCountRepository counts,
                         ReturnCustodyRepository custody,DirectSaleAllocationRepository directAllocations,
                         ReturnCustodyDisposalRepository disposals) {
        this.products = products; this.ledger = ledger; this.catalog = catalog;
        this.identities = identities; this.trace = trace; this.counts = counts; this.custody=custody; this.directAllocations=directAllocations; this.disposals=disposals;
    }

    @Transactional
    public ProductState enable(long id, ModeInput input) {
        Product p = lock(id);
        if (p.trackingMode == input.mode()) return new ProductState(id, p.trackingMode);
        if (p.trackingMode != Product.TrackingMode.NONE || input.mode() == Product.TrackingMode.NONE)
            throw error(HttpStatus.CONFLICT, "An enabled tracking mode cannot be changed");
        if (!p.active || !ledger.nonzeroWarehouseBalances(id).isEmpty())
            throw error(HttpStatus.CONFLICT, "Tracking requires an active product with zero stock at every warehouse");
        p.trackingMode = input.mode();
        return new ProductState(id, p.trackingMode);
    }

    public Page<IdentityView> identities(long id, int page, int size) {
        product(id);
        return identities.findByProductId(id, page(page, size)).map(StockTrackingService::view);
    }

    @Transactional
    public IdentityView register(long productId, IdentityInput input, String actor) {
        Product p = lock(productId);
        requireTracked(p);
        String code = normalize(input.code());
        if (p.trackingMode == Product.TrackingMode.SERIAL && input.expiryDate() != null)
            throw error(HttpStatus.BAD_REQUEST, "Expiry is only supported for lots");
        if (identities.findByProductIdAndCode(productId, code).isPresent())
            throw error(HttpStatus.CONFLICT, "That identity code is already registered for this product");
        StockIdentity i = new StockIdentity();
        i.productId = productId;
        i.code = code;
        i.expiryDate = input.expiryDate();
        i.registeredAt = Instant.now();
        i.registeredBy = actor;
        return view(identities.saveAndFlush(i));
    }

    public Page<TraceView> history(long id, int page, int size) {
        identity(id);
        return trace.findByIdentityId(id, page(page, size)).map(StockTrackingService::view);
    }

    @Transactional
    public List<TraceView> postManual(long identityId,MoveInput input,String actor) {
        return moveIdentity(identityId,input,actor,true);
    }

    @Transactional
    List<TraceView> post(long identityId, MoveInput input, String actor) {
        return moveIdentity(identityId,input,actor,false);
    }

    private List<TraceView> moveIdentity(long identityId,MoveInput input,String actor,boolean manual) {
        StockIdentity stock = identity(identityId);
        Product p = lock(stock.productId);
        requireTracked(p);
        String source = normalize(input.warehouse());
        String destination = input.toWarehouse() == null || input.toWarehouse().isBlank() ? null : normalize(input.toWarehouse());
        String reference = normalize(input.reference());
        boolean serial = p.trackingMode == Product.TrackingMode.SERIAL;
        long quantity = input.quantity();
        if (quantity < 1 || quantity > 1_000_000_000L || (serial && quantity != 1))
            throw error(HttpStatus.BAD_REQUEST, "Serial movements require one unit; use a valid quantity");
        if ((input.operation() == Operation.TRANSFER) != (destination != null) || source.equals(destination))
            throw error(HttpStatus.BAD_REQUEST, "Choose two different warehouses only for a transfer");
        if (trace.existsByIdentityIdAndReference(identityId, reference))
            throw error(HttpStatus.CONFLICT, "This reference already has movements for the selected identity");
        verifyWarehouse(p.id, source);
        if (destination != null) verifyWarehouse(p.id, destination);
        if (input.operation() != Operation.IN && trace.balance(identityId, source) < quantity)
            throw error(HttpStatus.CONFLICT, "Insufficient units for that lot or serial at the selected warehouse");
        if (manual && input.operation()!=Operation.OUT) requireUnexpired(stock);
        if (serial && input.operation() == Operation.IN) requireAvailableSerial(identityId);
        return switch (input.operation()) {
            case IN -> List.of(appendTrace(p, stock, source, quantity, reference, actor));
            case OUT -> List.of(appendTrace(p, stock, source, -quantity, reference, actor));
            case TRANSFER -> List.of(appendTrace(p, stock, source, -quantity, reference, actor),
                appendTrace(p, stock, destination, quantity, reference, actor));
        };
    }

    /** Internal scoped read used after the order service verifies the actual order line and warehouse. */
    public Page<AllocationOption> availableForAllocation(long productId,String warehouse,int page,int size) {
        if(page<0||size<1||size>100)throw error(HttpStatus.BAD_REQUEST,"Invalid page");
        Product p=product(productId);
        if(!p.active)throw error(HttpStatus.CONFLICT,"Product is inactive");
        if(p.trackingMode==Product.TrackingMode.NONE)return Page.empty(PageRequest.of(page,size));
        String source=normalize(warehouse);
        verifyWarehouse(productId,source);
        return trace.availableToAllocate(productId,source,businessDate(),PageRequest.of(page,size)).map(
                row -> new AllocationOption(row.getIdentityId(),row.getCode(),row.getAvailableQuantity(),row.getExpiryDate()));
    }

    /** The order delivery owns the transaction and records the issued ledger IDs with its immutable line. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public List<IssuedAllocation> issueForSale(long productId,String warehouse,long saleId,
            List<IssueAllocation> allocations,String actor){
        Product p=lock(productId);
        requireTracked(p);
        if(saleId<1||allocations==null||allocations.isEmpty()||allocations.size()>1000)
            throw error(HttpStatus.BAD_REQUEST,"A posted sale and its exact lot or serial allocations are required");
        String source=normalize(warehouse),reference="ORDER-SALE:"+saleId;
        verifyWarehouse(productId,source);
        LocalDate today=businessDate();
        var prepared=new LinkedHashMap<StockIdentity,Long>();
        var seen=new HashSet<Long>();
        for(var row:allocations){
            if(row==null||row.identityId()<1||row.quantity()<1||row.quantity()>1_000_000_000L||!seen.add(row.identityId()))
                throw error(HttpStatus.BAD_REQUEST,"Choose each identity once and enter a valid quantity");
            var identity=identity(row.identityId());
            if(identity.productId!=productId)throw error(HttpStatus.BAD_REQUEST,"A selected identity is not for this order-line product");
            if(identity.expiryDate!=null&&identity.expiryDate.isBefore(today))
                throw error(HttpStatus.CONFLICT,"An expired lot cannot be allocated for sales delivery");
            boolean serial=p.trackingMode==Product.TrackingMode.SERIAL;
            if(serial&&row.quantity()!=1)throw error(HttpStatus.BAD_REQUEST,"Each allocated serial must have quantity one");
            long available=trace.balance(identity.id,source);
            if(available<row.quantity()||(serial&&(available!=1||trace.total(identity.id)!=1)))
                throw error(HttpStatus.CONFLICT,"Insufficient identified stock at the order warehouse or inconsistent serial history");
            if(trace.existsByIdentityIdAndReference(identity.id,reference))
                throw error(HttpStatus.CONFLICT,"The selected identity already has a trace for this sale");
            prepared.put(identity,row.quantity());
        }
        var issued=new ArrayList<IssuedAllocation>();
        for(var selected:prepared.entrySet()){
            var identity=selected.getKey();long quantity=selected.getValue();
            var event=appendTrace(p,identity,source,-quantity,reference,actor);
            issued.add(new IssuedAllocation(identity.id,identity.code,quantity,event.ledgerId()));
        }
        return List.copyOf(issued);
    }

    /** Writes source links to the exact stock traces issued by the enclosing direct sale. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordDirectIssue(long saleId,List<IssuedAllocation> issued) {
        var rows=issued.stream().map(a->{
            var row=new DirectSaleAllocation();
            row.saleId=saleId; row.identityId=a.identityId(); row.ledgerId=a.ledgerId();
            row.code=a.code(); row.quantity=a.quantity();return row;
        }).toList();
        directAllocations.saveAllAndFlush(rows);
    }

    public Product.TrackingMode mode(long productId){
        return product(productId).trackingMode;
    }

    private static LocalDate businessDate(){return LocalDate.now(ZoneId.of("Asia/Kolkata"));}

    public QuantityView balance(long id, String warehouse) {
        product(id);
        String code = normalize(warehouse);
        return new QuantityView(code, ledger.balance(id, code));
    }

    public Page<CountView> counts(long id, int page, int size) {
        product(id);
        return counts.findByProductIdAndIdentityIdIsNull(id, page(page, size)).map(StockTrackingService::view);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public IdentityQuantityView identityBalance(long id,String warehouse) {
        var item=identity(id);
        String code=normalize(warehouse);
        verifyWarehouse(item.productId,code);
        return new IdentityQuantityView(code,trace.balance(id,code),latestTrace(id,code));
    }

    public Page<CountView> identityCounts(long id,int page,int size) {
        identity(id);
        return counts.findByIdentityId(id,page(page,size)).map(StockTrackingService::view);
    }

    public Page<CustodyView> quarantined(long id,int page,int size) {
        product(id);
        return custody.active(id,Custody.QUARANTINED,page(page,size))
                .map(row->new CustodyView(row.id,row.salesReturnId,row.productId,row.identityId,row.warehouse,row.quantity,row.disposition));
    }

    public Page<DisposalView> disposalHistory(long id,int page,int size) {
        product(id);
        return disposals.history(id,page(page,size)).map(StockTrackingService::view);
    }

    @Transactional
    public DisposalView recordDisposal(long id,DisposalInput input,String actor) {
        var item=custody.findById(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"Quarantine record not found."));
        lock(item.productId);
        if(item.disposition!=Custody.QUARANTINED)
            throw error(HttpStatus.CONFLICT,"Only quarantined goods can be marked as already disposed.");
        String reference=normalize(input.reference());
        if(input.reason()==null||input.reason().isBlank()||input.reason().length()>500)
            throw error(HttpStatus.BAD_REQUEST,"Enter a disposal reason of up to 500 characters.");
        String reason=input.reason().strip();
        var previous=disposals.findByCustodyId(id);
        if(previous.isPresent()) {
            var row=previous.get();
            if(row.reference.equals(reference)&&row.reason.equals(reason))return view(row);
            throw error(HttpStatus.CONFLICT,"Disposal was previously recorded with different details.");
        }
        var row=new ReturnCustodyDisposal();
        row.custodyId=id;row.reference=reference;row.reason=reason;
        row.recordedAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);row.recordedBy=actor;
        try { return view(disposals.saveAndFlush(row)); }
        catch(DataIntegrityViolationException ex){throw error(HttpStatus.CONFLICT,"This reference already belongs to another disposal.");}
    }

    /** Records non-sellable custody only; never appends to the sellable ledger. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void keepOutOfSellableStock(long returnId,long productId,Long identityId,Long outboundMovementId,
                                       String warehouse,long quantity,Custody disposition) {
        var p=lock(productId);
        String source=normalize(warehouse);
        if(returnId<1||quantity<1||quantity>1_000_000_000L||disposition==null)
            throw error(HttpStatus.BAD_REQUEST,"Provide a valid non-sellable return.");
        if(identityId!=null) {
            var registered=identity(identityId);
            if(!registered.productId.equals(productId)||p.trackingMode==Product.TrackingMode.NONE)
                throw error(HttpStatus.CONFLICT,"The original identity does not belong to the sold product.");
            verifyWarehouse(productId,source);
            if(p.trackingMode==Product.TrackingMode.SERIAL && (quantity!=1 || trace.total(identityId)!=0
                    || custody.existsByIdentityId(identityId)
                    || trace.findFirstByIdentityIdOrderByIdDesc(identityId)
                       .filter(e->e.ledgerId.equals(outboundMovementId)&&e.quantity==-1).isEmpty()))
                throw error(HttpStatus.CONFLICT,"This return is not the latest outbound movement for an absent serial.");
        }
        var row=new ReturnCustody();
        row.salesReturnId=returnId;row.productId=productId;row.identityId=identityId;row.warehouse=source;
        row.quantity=quantity;row.disposition=disposition;
        custody.saveAndFlush(row);
    }

    /** Called only from the enclosing purchase receipt transaction after the warehouse is verified. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public long receiveForProduct(long productId,long identityId,String warehouse,long quantity,String reference,String actor){
        StockIdentity registered=identity(identityId);
        if(!Objects.equals(registered.productId,productId))
            throw error(HttpStatus.BAD_REQUEST,"Lot or serial does not belong to the selected purchase product");
        return post(identityId,new MoveInput(Operation.IN,warehouse,null,quantity,reference),actor).getFirst().ledgerId();
    }

    /** Restock only sellable goods belonging to the original outbound sale allocation. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public long receiveSalesReturn(long productId,long identityId,long outboundMovementId,String warehouse,
                                   long quantity,String reference,String actor){
        Product product=lock(productId);
        requireTracked(product);
        StockIdentity registered=identity(identityId);
        if(!Objects.equals(registered.productId,productId))
            throw error(HttpStatus.CONFLICT,"The original identity does not belong to the sold product");
        if(registered.expiryDate!=null&&registered.expiryDate.isBefore(businessDate()))
            throw error(HttpStatus.CONFLICT,"Expired lots cannot be returned to sellable stock");
        if(product.trackingMode==Product.TrackingMode.SERIAL
                && trace.findFirstByIdentityIdOrderByIdDesc(identityId)
                .filter(event->event.ledgerId.equals(outboundMovementId)&&event.quantity==-1).isEmpty())
            throw error(HttpStatus.CONFLICT,"This sale is no longer the latest outbound movement for that serial");
        return post(identityId,new MoveInput(Operation.IN,warehouse,null,quantity,reference),actor).getFirst().ledgerId();
    }

    /** Supplier return orchestration supplies a previously received identity and owns the transaction. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public long returnToSupplier(long productId,long identityId,String warehouse,long quantity,String reference,String actor){
        StockIdentity registered=identity(identityId);
        if(!Objects.equals(registered.productId,productId))
            throw error(HttpStatus.BAD_REQUEST,"Lot or serial does not belong to the returned purchase product");
        // Expired/damaged identified stock may be returned to the supplier, but never sold via this path.
        return post(identityId,new MoveInput(Operation.OUT,warehouse,null,quantity,reference),actor).getFirst().ledgerId();
    }

    @Transactional
    public CountView recordCount(long id, CountInput input, String actor) {
        return recordCount(id,null,input,actor);
    }

    @Transactional
    public CountView recordIdentityCount(long identityId,CountInput input,String actor) {
        var item=identity(identityId);
        return recordCount(item.productId,item,input,actor);
    }

    private CountView recordCount(long id,StockIdentity item,CountInput input,String actor) {
        Product p=lock(id);
        if(!p.active||(item==null)!=(p.trackingMode==Product.TrackingMode.NONE))
            throw error(HttpStatus.CONFLICT,"Choose an active product and count tracked goods by their identity.");
        String warehouse=normalize(input.warehouse()), reference=normalize(input.reference());
        if(input.reason()==null || input.reason().isBlank() || input.reason().length()>500
                || input.expectedQuantity()==null || input.expectedQuantity()<0
                || input.countedQuantity()==null || input.countedQuantity()<0)
            throw error(HttpStatus.BAD_REQUEST,"Enter a valid count and a reason of up to 500 characters.");
        String reason=input.reason().strip();
        Long identityId=item==null?null:item.id;
        var previous=counts.findByReference(reference);
        if(previous.isPresent()) {
            StockCount row=previous.get();
            if(row.productId.equals(id)&&Objects.equals(row.identityId,identityId)&&row.warehouse.equals(warehouse)
                    && row.expectedQuantity==input.expectedQuantity()&&row.countedQuantity==input.countedQuantity()
                    && row.reason.equals(reason)&&Objects.equals(row.reviewedTraceId,input.reviewedTraceId()))return view(row);
            throw error(HttpStatus.CONFLICT,"That count reference belongs to another request.");
        }
        if(item!=null){
            verifyWarehouse(id,warehouse);
            if(input.reviewedTraceId()==null || input.reviewedTraceId()!=latestTrace(item.id,warehouse))
                throw error(HttpStatus.CONFLICT,"Stock movements changed or were not reviewed. Check the identity balance again.");
        } else if(input.reviewedTraceId()!=null) {
            throw error(HttpStatus.BAD_REQUEST,"Movement review IDs are only used for identity counts.");
        }
        long expected=item==null?ledger.balance(id,warehouse):trace.balance(item.id,warehouse);
        long counted=input.countedQuantity();
        if(expected<0||expected!=input.expectedQuantity())
            throw error(HttpStatus.CONFLICT,"Expected stock changed; check the current balance before confirming.");
        long difference=counted-expected;
        if(Math.abs(difference)>1_000_000_000L)
            throw error(HttpStatus.BAD_REQUEST,"Count correction exceeds the allowed movement size.");
        if(item!=null) {
            if(p.trackingMode==Product.TrackingMode.SERIAL) {
                if(expected>1||counted>1)throw error(HttpStatus.BAD_REQUEST,"A serial count must be zero or one.");
                if(difference>0)requireAvailableSerial(item.id);
            }
            if(difference>0)requireUnexpired(item);
        }
        StockCount row=new StockCount();
        row.productId=id;row.warehouse=warehouse;row.reference=reference;row.identityId=identityId;
        row.expectedQuantity=expected;row.countedQuantity=counted;row.reason=reason;row.reviewedTraceId=input.reviewedTraceId();
        row.recordedAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);row.recordedBy=actor;
        try { counts.saveAndFlush(row); }
        catch(DataIntegrityViolationException ex){throw error(HttpStatus.CONFLICT,"That count reference belongs to another request.");}
        if(difference!=0) {
            if(item!=null)row.ledgerId=appendTrace(p,item,warehouse,difference,"COUNT:"+row.id,actor).ledgerId();
            else row.ledgerId=catalog.move(new CatalogService.StockInput(id,warehouse,Math.abs(difference),
                    difference>0?CatalogService.Direction.IN:CatalogService.Direction.OUT,"COUNT:"+row.id),actor).id;
        }
        return view(row);
    }

    private void requireUnexpired(StockIdentity item) {
        if(item.expiryDate!=null&&item.expiryDate.isBefore(businessDate()))
            throw error(HttpStatus.CONFLICT,"Expired lots cannot be received into or transferred between sellable locations.");
    }
    private void requireAvailableSerial(long id) {
        if(trace.total(id)!=0||custody.existsByIdentityId(id))
            throw error(HttpStatus.CONFLICT,"That serial is already in stock or held outside sellable inventory.");
    }

    private long latestTrace(long identity,String warehouse){
        return trace.findFirstByIdentityIdAndWarehouseOrderByIdDesc(identity,warehouse).map(row->row.id).orElse(0L);
    }

    private TraceView appendTrace(Product p, StockIdentity identity, String warehouse, long quantity, String reference, String actor) {
        StockMovement move = catalog.moveWithTracking(new CatalogService.StockInput(p.id, warehouse, Math.abs(quantity),
            quantity > 0 ? CatalogService.Direction.IN : CatalogService.Direction.OUT, "TRACE:" + identity.id + ":" + reference),
            actor, p.trackingMode);
        StockTrace row = new StockTrace();
        row.identityId = identity.id; row.ledgerId = move.id; row.warehouse = warehouse;
        row.quantity = quantity; row.reference = reference; row.recordedAt = move.recordedAt;
        return view(trace.save(row));
    }

    private void verifyWarehouse(long product, String warehouse) {
        if (ledger.balance(product, warehouse) != trace.warehouseTotal(product, warehouse))
            throw error(HttpStatus.CONFLICT, "Tracking history does not reconcile; stock was not changed");
    }
    private Product lock(long id) {
        return Hibernate.unproxy(products.lockById(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Product not found")), Product.class);
    }
    private Product product(long id) {
        return products.findById(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Product not found"));
    }
    private StockIdentity identity(long id) {
        return identities.findById(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Lot or serial not found"));
    }
    private static void requireTracked(Product p) {
        if (!p.active || p.trackingMode == Product.TrackingMode.NONE)
            throw error(HttpStatus.CONFLICT, "Choose an active product with lot or serial tracking enabled");
    }
    private static Pageable page(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw error(HttpStatus.BAD_REQUEST, "Invalid page");
        return PageRequest.of(page, size, Sort.by("id").descending());
    }
    private static String normalize(String raw) {
        if (raw == null) throw error(HttpStatus.BAD_REQUEST, "A warehouse or code is required");
        String value = raw.strip().toUpperCase(Locale.ROOT);
        if (value.isBlank() || value.length() > 80 || value.codePoints().anyMatch(Character::isISOControl))
            throw error(HttpStatus.BAD_REQUEST, "Invalid warehouse or code");
        return value;
    }
    private static IdentityView view(StockIdentity i) { return new IdentityView(i.id, i.code, i.expiryDate, i.registeredAt); }
    private static TraceView view(StockTrace r) { return new TraceView(r.ledgerId, r.warehouse, r.quantity, r.reference, r.recordedAt); }
    private static DisposalView view(ReturnCustodyDisposal row){
        return new DisposalView(row.id,row.custodyId,row.reference,row.reason,row.recordedAt,row.recordedBy);
    }
    private static CountView view(StockCount r) {
        return new CountView(r.id, r.warehouse, r.expectedQuantity, r.countedQuantity,
            r.reference, r.reason, r.ledgerId, r.recordedAt, r.recordedBy);
    }
    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }
}
