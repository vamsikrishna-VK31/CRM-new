package com.crmnew.purchasing;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PurchaseReturnRepository extends JpaRepository<PurchaseReturn, Long> {
    interface LineBalance {
        Long getProductId();
        Long getQuantity();
    }

    Optional<PurchaseReturn> findByReference(String reference);
    Page<PurchaseReturn> findByOrderId(long orderId, Pageable pageable);

    @Query("""
        select line.productId as productId, sum(line.quantity) as quantity
        from PurchaseReturnLine line where line.returnRecord.order.id=:orderId
        group by line.productId
        """)
    List<LineBalance> quantities(@Param("orderId") long orderId);
}
