package com.crmnew.purchasing;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.Collection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, Long> {
    boolean existsByReference(String reference);
    @Override
    @EntityGraph(attributePaths = "vendor")
    Page<PurchaseOrder> findAll(Pageable page);
    @EntityGraph(attributePaths = "vendor")
    Page<PurchaseOrder> findByStatusIn(Collection<PurchaseOrder.Status> statuses, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PurchaseOrder p where p.id = :id")
    Optional<PurchaseOrder> lockById(@Param("id") long id);
}
