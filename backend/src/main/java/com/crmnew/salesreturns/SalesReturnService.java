package com.crmnew.salesreturns;

import com.crmnew.catalog.CatalogService;
import com.crmnew.sales.SaleRepository;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.*;
import java.time.Instant;
import java.util.*;

@Service
public class SalesReturnService {
    private static final int MAX_QTY = 1_000_000_000;
    private final SalesReturnRepository returns;
    private final SaleRepository sales;
    private final CatalogService catalog;

    public record PostReturn(@NotNull @Positive Long saleId, @Min(1) @Max(MAX_QTY) long quantity,
                             @NotBlank @Size(max=80) String reference, @NotBlank @Size(max=500) String reason) {}
    public record ReturnView(long id, String creditNumber, String reference, long saleId, long productId, String warehouse,
                             long quantity, BigDecimal subtotal, BigDecimal tax, BigDecimal total, BigDecimal productCost,
                             String reason, Instant recordedAt, String recordedBy) {}
    public record PageView(List<ReturnView> content, int number, int size, long totalElements, int totalPages) {}

    public SalesReturnService(SalesReturnRepository returns, SaleRepository sales, CatalogService catalog) {
        this.returns=returns;this.sales=sales;this.catalog=catalog;
    }

    @Transactional(readOnly=true)
    public PageView list(int page,int size) {
        if(page<0||size<1||size>100)throw fail(HttpStatus.BAD_REQUEST,"Use a non-negative page and a page size from 1 to 100.");
        var result=returns.findAll(PageRequest.of(page,size,Sort.by("id").descending()));
        return new PageView(result.stream().map(this::view).toList(),page,size,result.getTotalElements(),result.getTotalPages());
    }

    @Transactional(readOnly=true)
    public ReturnView get(long id) {
        return view(returns.findById(id).orElseThrow(()->fail(HttpStatus.NOT_FOUND,"Sales return not found.")));
    }

    @Transactional(readOnly=true)
    public SalesReturnRepository.Totals totals(long saleId) {
        return returns.totalsBySale(saleId);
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

        // Invoice issuance, payment and return adjustment serialize on the original sale row.
        var sale=sales.lockById(request.saleId()).orElseThrow(()->fail(HttpStatus.NOT_FOUND,"Posted sale not found."));
        var existing=returns.findByReference(reference);
        if(existing.isPresent()){
            var prior=existing.get();
            if(prior.saleId.equals(sale.id)&&prior.quantity==request.quantity()&&prior.reason.equals(reason))return view(prior);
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
        row.quantity=request.quantity();row.subtotal=subtotal;row.tax=tax;row.total=credit;
        row.productCost=sale.unitCost.multiply(BigDecimal.valueOf(row.quantity)).setScale(2,RoundingMode.UNNECESSARY);
        if(row.productCost.precision()>19)throw fail(HttpStatus.CONFLICT,"The historical product cost exceeds the supported range.");
        row.reason=reason;row.recordedAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);row.recordedBy=actor;
        returns.saveAndFlush(row);
        catalog.move(new CatalogService.StockInput(sale.productId,sale.warehouse,row.quantity,
                CatalogService.Direction.IN,"SALES_RETURN:"+row.id),actor);
        sale.credited=sale.credited.add(credit);
        sales.saveAndFlush(sale);
        return view(row);
    }

    private BigDecimal share(BigDecimal value,long returned,long sold) {
        return value.multiply(BigDecimal.valueOf(returned)).divide(BigDecimal.valueOf(sold),2,RoundingMode.HALF_UP);
    }
    private ReturnView view(SalesReturn r) {
        return new ReturnView(r.id,String.format(Locale.ROOT,"CRN-%08d",r.id),r.reference,r.saleId,r.productId,r.warehouse,
                r.quantity,r.subtotal,r.tax,r.total,r.productCost,r.reason,r.recordedAt,r.recordedBy);
    }
    private static ResponseStatusException fail(HttpStatus status,String reason){return new ResponseStatusException(status,reason);}
}
