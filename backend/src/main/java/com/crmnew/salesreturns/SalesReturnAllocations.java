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
        from crm_order_stock_allocation a join crm_order_line l on a.order_line_id=l.id
          join crm_stock_identity i on i.id=a.identity_id and i.product_id=l.product_id
        where l.posted_sale_id=:saleId
        """;
    String REMAINING = """
        a.quantity-coalesce((select sum(r.quantity) from crm_sales_return_allocation r where r.source_allocation_id=a.id),0)
        """;
    String SELECT = """
        select a.id "sourceAllocationId", a.identity_id "identityId", a.ledger_id "outboundMovementId",
               a.code code, i.expiry_date "expiryDate", (
        """ + REMAINING + ") \"remainingQuantity\" ";
    String ELIGIBLE = " and (" + REMAINING + ")>0 and (i.expiry_date is null or i.expiry_date>=:today) ";
    @Query(value=SELECT+SOURCE+ELIGIBLE+" order by a.id",countQuery="select count(*) "+SOURCE+ELIGIBLE,nativeQuery=true)
    Page<Source> available(@Param("saleId") long saleId,@Param("today") LocalDate today,Pageable pageable);

    @Query(value=SELECT+SOURCE+" and a.id in (:ids)",nativeQuery=true)
    List<Source> selected(@Param("saleId") long saleId,@Param("ids") Collection<Long> ids);

    @Query(value="""
        select r.sales_return_id "salesReturnId", r.source_allocation_id "sourceAllocationId",
               a.ledger_id "outboundMovementId", r.movement_id "movementId", r.quantity quantity, a.code code
        from crm_sales_return_allocation r join crm_order_stock_allocation a on a.id=r.source_allocation_id
        where r.sales_return_id in (:ids) order by r.sales_return_id,r.source_allocation_id
        """,nativeQuery=true)
    List<Receipt> receipts(@Param("ids") Collection<Long> ids);
}
