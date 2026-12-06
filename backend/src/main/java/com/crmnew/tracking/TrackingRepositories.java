package com.crmnew.tracking;

import java.util.Optional;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface StockIdentityRepository extends JpaRepository<StockIdentity, Long> {
    Page<StockIdentity> findByProductId(long productId, Pageable page);
    Optional<StockIdentity> findByProductIdAndCode(long productId, String code);
}

interface StockTraceRepository extends JpaRepository<StockTrace, Long> {
    Page<StockTrace> findByIdentityId(long identityId, Pageable page);
    boolean existsByIdentityIdAndReference(long identityId, String reference);
    @Query("select coalesce(sum(t.quantity),0) from StockTrace t where t.identityId=:identity and t.warehouse=:warehouse")
    long balance(@Param("identity") long identity, @Param("warehouse") String warehouse);
    @Query("select coalesce(sum(t.quantity),0) from StockTrace t where t.identityId=:identity")
    long total(@Param("identity") long identity);
    @Query("""
        select coalesce(sum(t.quantity),0) from StockTrace t join StockIdentity i on i.id=t.identityId
        where i.productId=:product and t.warehouse=:warehouse
        """)
    long warehouseTotal(@Param("product") long product, @Param("warehouse") String warehouse);
}

interface StockCountRepository extends JpaRepository<StockCount, Long> {
    Optional<StockCount> findByReference(String reference);
    Page<StockCount> findByProductId(long productId, Pageable page);
}
