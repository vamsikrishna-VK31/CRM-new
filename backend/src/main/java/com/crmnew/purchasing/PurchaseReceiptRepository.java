package com.crmnew.purchasing;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface PurchaseReceiptRepository extends JpaRepository<PurchaseReceipt, Long> {
    interface ReceiptQuantity { Long getProductId(); Long getQuantity(); }
    Optional<PurchaseReceipt> findByReference(String reference);
    Page<PurchaseReceipt> findByOrderId(long order, Pageable pageable);

    @Query("""
        select row.productId as productId,sum(row.quantity) as quantity from PurchaseReceiptLine row
        where row.receipt.order.id=:orderId group by row.productId
        """)
    List<ReceiptQuantity> quantities(@Param("orderId") long orderId);
}

interface PurchaseReceiptLineRepository extends JpaRepository<PurchaseReceiptLine, Long> {}
