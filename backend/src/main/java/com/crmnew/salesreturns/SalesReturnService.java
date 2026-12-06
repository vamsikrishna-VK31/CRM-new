package com.crmnew.salesreturns;

import com.crmnew.catalog.CatalogService;
import com.crmnew.sales.SaleRepository;
import com.crmnew.tracking.StockTrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.*;
import java.time.*;
import java.util.*;

@Service
public class SalesReturnService {
    private static final int MAX_QTY = 1_000_000_000;
    private final SalesReturnRepository returns;
    private final SaleRepository sales;
    private final CatalogService catalog;
    private final SalesReturnAllocations allocations;
    private final StockTrackingService tracking;

    public enum Disposition { SELLABLE, QUARANTINED, DISCARDED }

    public record SelectedAllocation(@NotNull @Positive Long sourceAllocationId,@Min(1) @Max(MAX_QTY) long quantity) {}
    public record ReturnOption(long sourceAllocationId,String code,long remainingQuantity,LocalDate expiryDate,
                               long outboundMovementId) {}
    public record ReturnOptions(boolean tracked, Page<ReturnOption> options) {}
    public record AllocationView(long sourceAllocationId,String code,long quantity,long outboundMovementId,
                                 Long inboundMovementId) {}
    public record PostReturn(@NotNull @Positive Long saleId, @Min(1) @Max(MAX_QTY) long quantity,
                             @NotBlank @Size(max=80) String reference, @NotBlank @Size(max=500) String reason,
                             @Size(max=1000) List<@NotNull @Valid SelectedAllocation> allocations,Disposition disposition) {
        public PostReturn(Long saleId,long quantity,String reference,String reason){
            this(saleId,quantity,reference,reason,null,null);
        }
        public PostReturn(Long saleId,long quantity,String reference,String reason,List<SelectedAllocation> allocations){
            this(saleId,quantity,reference,reason,allocations,null);
        }
    }
    public record ReturnView(long id, String creditNumber, String reference, long saleId, long productId, String warehouse,
                             long quantity, BigDecimal subtotal, BigDecimal tax, BigDecimal total, BigDecimal productCost,
                             String reason, Instant recordedAt, String recordedBy, List<AllocationView> allocations,Disposition disposition) {}
    public record PageView(List<ReturnView> content, int number, int size, long totalElements, int totalPages) {}

    public SalesReturnService(SalesReturnRepository returns, SaleRepository sales, CatalogService catalog,
                              SalesReturnAllocations allocations,StockTrackingService tracking) {
        this.returns=returns;this.sales=sales;this.catalog=catalog;this.allocations=allocations;this.tracking=tracking;
    }

    @Transactional(readOnly=true)
    public PageView list(int page,int size) {
        if(page<0||size<1||size>100)throw fail(HttpStatus.BAD_REQUEST,"Use a non-negative page and a page size from 1 to 100.");
        var result=returns.findAll(PageRequest.of(page,size,Sort.by("id").descending()));
        var receipts=receipts(result.stream().map(row->row.id).toList());
        return new PageView(result.stream().map(row->view(row,receipts.getOrDefault(row.id,List.of()))).toList(),
                page,size,result.getTotalElements(),result.getTotalPages());
    }

    @Transactional(readOnly=true)
    public ReturnView get(long id) {
        return view(returns.findById(id).orElseThrow(()->fail(HttpStatus.NOT_FOUND,"Sales return not found.")),forReturn(id));
    }

    @Transactional(readOnly=true)
    public SalesReturnRepository.Totals totals(long saleId) {
        return returns.totalsBySale(saleId);
    }

    @Transactional(readOnly=true)
    public ReturnOptions options(long saleId,int page,int size) {
        return options(saleId,page,size,false);
    }

    @Transactional(readOnly=true)
    public ReturnOptions options(long saleId,int page,int size,boolean includeNonSellable) {
        if(page<0||size<1||size>100)throw fail(HttpStatus.BAD_REQUEST,"Use a non-negative page and a page size from 1 to 100.");
        var sale=sales.findById(saleId).orElseThrow(()->fail(HttpStatus.NOT_FOUND,"Posted sale not found."));
        var product=catalog.detail(sale.productId);
        boolean tracked=product.trackingMode()!=com.crmnew.catalog.Product.TrackingMode.NONE;
        var pageable=PageRequest.of(page,size);
        var available=tracked?allocations.available(saleId,LocalDate.now(ZoneId.of("Asia/Kolkata")),includeNonSellable,pageable)
                .map(a->new ReturnOption(a.getSourceAllocationId(),a.getCode(),a.getRemainingQuantity(),
                        a.getExpiryDate(),a.getOutboundMovementId())):Page.<ReturnOption>empty(pageable);
        return new ReturnOptions(tracked,available);
    }

    @Transactional
    public ReturnView post(PostReturn request,String actor) {
        if(request.saleId()==null||request.saleId()<1||request.quantity()<1||request.quantity()>MAX_QTY
                ||request.reference()==null||request.reason()==null) {
            throw fail(HttpStatus.BAD_REQUEST,"Enter the posted sale ID, return quantity, reference and reason.");
        }
        String reference=request.reference().strip().toUpperCase(Locale.ROOT);
        String reason=request.reason().strip();
        if(!reference.matches("[A-Z0-9][A-Z0-9._:-]{0,79}")||reason.isBlank()||reason.length()>500) {
            throw fail(HttpStatus.BAD_REQUEST,"Reference must use 1–80 letters, digits or . _ : -; reason must use 1–500 characters.");
        }

        var selected=selection(request);
        Disposition disposition=request.disposition()==null?Disposition.SELLABLE:request.disposition();
        boolean sellable=disposition==Disposition.SELLABLE;

        // Invoice issuance, payment and return adjustment serialize on the original sale row.
        var sale=sales.lockById(request.saleId()).orElseThrow(()->fail(HttpStatus.NOT_FOUND,"Posted sale not found."));
        var existing=returns.findByReference(reference);
        if(existing.isPresent()){
            var prior=existing.get();
            if(prior.saleId.equals(sale.id)&&prior.quantity==request.quantity()&&prior.reason.equals(reason)&&prior.disposition==disposition){
                var received=forReturn(prior.id);
                var exact=received.stream().map(a->new SelectedAllocation(a.sourceAllocationId(),a.quantity())).toList();
                if(exact.equals(selected))return view(prior,received);
            }
            throw fail(HttpStatus.CONFLICT,"This return reference has already been used for a different request.");
        }

        var previous=returns.totalsBySale(sale.id);
        if(sale.credited.compareTo(previous.getTotal())!=0) {
            throw fail(HttpStatus.CONFLICT,"The sale and return credit records disagree. Do not retry until reviewed.");
        }
        long remainingUnits=sale.quantity-previous.getQuantity();
        if(request.quantity()>remainingUnits)throw fail(HttpStatus.CONFLICT,"Return quantity exceeds the remaining sold units.");

        long totalReturned=previous.getQuantity()+request.quantity();
        // Incremental cumulative allocation ensures separately returned units add up to the exact sale snapshot.
        BigDecimal subtotal=share(sale.subtotal,totalReturned,sale.quantity).subtract(previous.getSubtotal());
        BigDecimal tax=share(sale.tax,totalReturned,sale.quantity).subtract(previous.getTax());
        BigDecimal credit=subtotal.add(tax);
        BigDecimal outstanding=sale.total.subtract(sale.paid).subtract(sale.credited);
        if(credit.compareTo(outstanding)>0) {
            throw fail(HttpStatus.CONFLICT,"Credit exceeds the uncollected balance. Returns that require a cash refund cannot be posted here.");
        }

        var row=new SalesReturn();
        row.reference=reference;row.saleId=sale.id;row.productId=sale.productId;row.warehouse=sale.warehouse;
        row.quantity=request.quantity();row.subtotal=subtotal;row.tax=tax;row.total=credit;row.disposition=disposition;
        // Unusable goods do not restore inventory value or reverse the original recorded cost.
        row.productCost=sellable?sale.unitCost.multiply(BigDecimal.valueOf(row.quantity)).setScale(2,RoundingMode.UNNECESSARY)
                :BigDecimal.ZERO.setScale(2);
        if(row.productCost.precision()>19)throw fail(HttpStatus.CONFLICT,"The historical product cost exceeds the supported range.");
        row.reason=reason;row.recordedAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);row.recordedBy=actor;
        boolean tracked=catalog.detail(sale.productId).trackingMode()!=com.crmnew.catalog.Product.TrackingMode.NONE;
        if(tracked&&selected.isEmpty())
            throw fail(HttpStatus.CONFLICT,"Choose original allocations for all returned tracked units.");
        if(!tracked&&!selected.isEmpty())
            throw fail(HttpStatus.BAD_REQUEST,"This product does not use lot or serial allocations.");
        Map<Long,SalesReturnAllocations.Source> sources=new HashMap<>();
        if(!selected.isEmpty()){
            var ids=selected.stream().map(SelectedAllocation::sourceAllocationId).toList();
            allocations.selected(sale.id,ids).forEach(a->sources.put(a.getSourceAllocationId(),a));
            for(var item:selected){
                var source=sources.get(item.sourceAllocationId());
                if(source==null||item.quantity()>source.getRemainingQuantity()){
                    throw fail(HttpStatus.CONFLICT,"Choose original lots or serials with enough unreturned units for this sale.");
                }
            }
        }
        returns.saveAndFlush(row);
        var received=new ArrayList<AllocationView>();
        if(selected.isEmpty()){
            if(sellable)catalog.move(new CatalogService.StockInput(sale.productId,sale.warehouse,row.quantity,
                    CatalogService.Direction.IN,"SALES_RETURN:"+row.id),actor);
            else tracking.keepOutOfSellableStock(row.id,sale.productId,null,null,sale.warehouse,row.quantity,
                    StockTrackingService.Custody.valueOf(disposition.name()));
        }else{
            var records=new ArrayList<SalesReturnAllocation>();
            for(var item:selected){
                var source=sources.get(item.sourceAllocationId());
                Long inbound=null;
                if(sellable)inbound=tracking.receiveSalesReturn(sale.productId,source.getIdentityId(),source.getOutboundMovementId(),
                        sale.warehouse,item.quantity(),"CUSTOMER-RETURN:"+row.id,actor);
                else tracking.keepOutOfSellableStock(row.id,sale.productId,source.getIdentityId(),source.getOutboundMovementId(),
                        sale.warehouse,item.quantity(),StockTrackingService.Custody.valueOf(disposition.name()));
                var link=new SalesReturnAllocation();
                link.salesReturnId=row.id;
                if(Boolean.TRUE.equals(source.getDirect()))link.directSourceAllocationId=item.sourceAllocationId();
                else link.sourceAllocationId=item.sourceAllocationId();
                link.movementId=inbound;link.quantity=item.quantity();
                records.add(link);
                received.add(new AllocationView(item.sourceAllocationId(),source.getCode(),item.quantity(),
                        source.getOutboundMovementId(),inbound));
            }
            allocations.saveAllAndFlush(records);
        }
        sale.credited=sale.credited.add(credit);
        sales.saveAndFlush(sale);
        return view(row,List.copyOf(received));
    }

    private BigDecimal share(BigDecimal value,long returned,long sold) {
        return value.multiply(BigDecimal.valueOf(returned)).divide(BigDecimal.valueOf(sold),2,RoundingMode.HALF_UP);
    }
    private List<SelectedAllocation> selection(PostReturn request){
        if(request.allocations()==null||request.allocations().isEmpty())return List.of();
        if(request.allocations().size()>1000)throw fail(HttpStatus.BAD_REQUEST,"Select up to 1000 original allocations.");
        var selected=new TreeMap<Long,SelectedAllocation>();
        long quantity=0;
        for(var item:request.allocations()){
            if(item==null||item.sourceAllocationId()==null||item.sourceAllocationId()<1
                    ||item.quantity()<1||item.quantity()>MAX_QTY||selected.putIfAbsent(item.sourceAllocationId(),item)!=null)
                throw fail(HttpStatus.BAD_REQUEST,"Choose each original allocation once with a valid quantity.");
            quantity+=item.quantity();
        }
        if(quantity!=request.quantity())throw fail(HttpStatus.BAD_REQUEST,"Allocated quantities must equal the return quantity.");
        return List.copyOf(selected.values());
    }

    private Map<Long,List<AllocationView>> receipts(List<Long> ids){
        if(ids.isEmpty())return Map.of();
        var grouped=new HashMap<Long,List<AllocationView>>();
        for(var r:allocations.receipts(ids)){
            grouped.computeIfAbsent(r.getSalesReturnId(),id->new ArrayList<>())
                    .add(new AllocationView(r.getSourceAllocationId(),r.getCode(),r.getQuantity(),
                            r.getOutboundMovementId(),r.getMovementId()));
        }
        grouped.replaceAll((key,value)->List.copyOf(value));
        return grouped;
    }
    private List<AllocationView> forReturn(long id){return receipts(List.of(id)).getOrDefault(id,List.of());}
    private ReturnView view(SalesReturn r,List<AllocationView> received) {
        return new ReturnView(r.id,String.format(Locale.ROOT,"CRN-%08d",r.id),r.reference,r.saleId,r.productId,r.warehouse,
                r.quantity,r.subtotal,r.tax,r.total,r.productCost,r.reason,r.recordedAt,r.recordedBy,received,r.disposition);
    }
    private static ResponseStatusException fail(HttpStatus status,String reason){return new ResponseStatusException(status,reason);}
}
