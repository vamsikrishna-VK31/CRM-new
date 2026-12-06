package com.crmnew.salesreturns;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface SalesReturnAllocations extends JpaRepository<SalesReturnAllocation,Long> {
    interface Source {
        Long getSourceAllocationId();
        Long getIdentityId();
        Long getOutboundMovementId();
        String getCode();
        LocalDate getExpiryDate();
        Long getRemainingQuantity();
        Boolean getDirect();
    }
    interface Receipt {
        Long getSalesReturnId();
        Long getSourceAllocationId();
        Long getOutboundMovementId();
        Long getMovementId();
        Long getQuantity();
        String getCode();
    }
    String SOURCE = """
        from (
          select a.id,a.identity_id,a.ledger_id,a.code,i.expiry_date,
             a.quantity-coalesce((select sum(r.quantity) from crm_sales_return_allocation r where r.source_allocation_id=a.id),0) as remaining,
             false as direct_origin
          from crm_order_stock_allocation a join crm_order_line l on a.order_line_id=l.id
            join crm_stock_identity i on i.id=a.identity_id and i.product_id=l.product_id
          where a.sale_id=:saleId
          union all
          select a.id,a.identity_id,a.ledger_id,a.code,i.expiry_date,
             a.quantity-coalesce((select sum(r.quantity) from crm_sales_return_allocation r where r.direct_source_allocation_id=a.id),0) as remaining,
             true as direct_origin
          from crm_direct_sale_allocation a join crm_sale s on a.sale_id=s.id
            join crm_stock_identity i on i.id=a.identity_id and i.product_id=s.product_id
          where a.sale_id=:saleId
        ) source
        """;
    String SELECT = """
        select source.id "sourceAllocationId", source.identity_id "identityId", source.ledger_id "outboundMovementId",
               source.code code, source.expiry_date "expiryDate", source.remaining "remainingQuantity",
               source.direct_origin "direct"
        """;
    String ELIGIBLE = " where source.remaining>0 and (:includeNonSellable=true or source.expiry_date is null or source.expiry_date>=:today) ";
    @Query(value=SELECT+SOURCE+ELIGIBLE+" order by source.id",countQuery="select count(*) "+SOURCE+ELIGIBLE,nativeQuery=true)
    Page<Source> available(@Param("saleId") long saleId,@Param("today") LocalDate today,
                           @Param("includeNonSellable") boolean includeNonSellable,Pageable pageable);

    @Query(value=SELECT+SOURCE+" where source.id in (:ids)",nativeQuery=true)
    List<Source> selected(@Param("saleId") long saleId,@Param("ids") Collection<Long> ids);

    @Query(value="""
        select r.sales_return_id "salesReturnId", coalesce(a.id,d.id) "sourceAllocationId",
               coalesce(a.ledger_id,d.ledger_id) "outboundMovementId", r.movement_id "movementId",
               r.quantity quantity, coalesce(a.code,d.code) code
        from crm_sales_return_allocation r
          left join crm_order_stock_allocation a on a.id=r.source_allocation_id
          left join crm_direct_sale_allocation d on d.id=r.direct_source_allocation_id
        where r.sales_return_id in (:ids) order by r.sales_return_id,coalesce(a.id,d.id)
        """,nativeQuery=true)
    List<Receipt> receipts(@Param("ids") Collection<Long> ids);
}
