package com.crmnew.purchasing;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface PurchaseReturnAllocations extends JpaRepository<PurchaseReturnAllocation,Long> {
    interface Used { Long getAllocationId(); Long getQuantity(); }
    @Query("""
        select a.receiptAllocation.id as allocationId,sum(a.quantity) as quantity
        from PurchaseReturnAllocation a where a.receiptAllocation.id in :ids group by a.receiptAllocation.id
        """)
    List<Used> used(@Param("ids") Collection<Long> ids);
}

interface SupplierReceiptAllocationSources extends JpaRepository<PurchaseReceiptAllocation,Long> {
    interface Option {
        Long getReceiptAllocationId();
        Long getIdentityId();
        String getCode();
        String getReceiptReference();
        Long getRemainingQuantity();
        Long getAvailableQuantity();
    }

    @Query(value="""
      select a.id "receiptAllocationId", a.identity_id "identityId", i.code code, r.reference "receiptReference",
          (a.quantity-coalesce((select sum(v.quantity) from crm_purchase_return_allocation v where v.receipt_allocation_id=a.id),0)) "remainingQuantity",
          coalesce((select sum(t.quantity) from crm_stock_trace t where t.identity_id=a.identity_id and t.warehouse=o.warehouse),0) "availableQuantity"
      from crm_purchase_receipt_allocation a
        join crm_purchase_receipt_line l on l.id=a.receipt_line_id
        join crm_purchase_receipt r on r.id=l.receipt_id
        join crm_purchase_order o on o.id=r.purchase_order_id
        join crm_stock_identity i on i.id=a.identity_id
      where r.purchase_order_id=:orderId and l.product_id=:productId
        and a.quantity>coalesce((select sum(v.quantity) from crm_purchase_return_allocation v where v.receipt_allocation_id=a.id),0)
      order by r.id desc,a.id desc
      """,countQuery="""
      select count(*) from crm_purchase_receipt_allocation a
        join crm_purchase_receipt_line l on l.id=a.receipt_line_id
        join crm_purchase_receipt r on r.id=l.receipt_id
      where r.purchase_order_id=:orderId and l.product_id=:productId
        and a.quantity>coalesce((select sum(v.quantity) from crm_purchase_return_allocation v where v.receipt_allocation_id=a.id),0)
      """,nativeQuery=true)
    Page<Option> options(@Param("orderId") long orderId,@Param("productId") long productId,Pageable page);
}
