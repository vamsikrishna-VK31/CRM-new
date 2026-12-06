package com.crmnew.purchasing;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SupplierSettlementRepository extends JpaRepository<SupplierSettlementEntry, Long> {
    interface AmountByType {
        SupplierSettlementService.Type getType();
        BigDecimal getAmount();
    }
    Optional<SupplierSettlementEntry> findByReference(String reference);
    List<SupplierSettlementEntry> findByBatchReferenceOrderByOrderIdAsc(String batchReference);
    Page<SupplierSettlementEntry> findByOrderId(long orderId, Pageable page);
    @Query("""
        select e.type as type, sum(e.amount) as amount from SupplierSettlementEntry e
        where e.orderId = :id group by e.type
        """)
    List<AmountByType> totals(@Param("id") long orderId);
}
