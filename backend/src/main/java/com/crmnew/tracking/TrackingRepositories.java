package com.crmnew.tracking;

import java.util.Optional;
import java.time.LocalDate;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface StockIdentityRepository extends JpaRepository<StockIdentity, Long> {
    Page<StockIdentity> findByProductId(long productId, Pageable page);
    Optional<StockIdentity> findByProductIdAndCode(long productId, String code);
}

interface StockTraceRepository extends JpaRepository<StockTrace, Long> {
    Page<StockTrace> findByIdentityId(long identityId, Pageable page);
    interface AllocationBalance {
        Long getIdentityId();
        String getCode();
        LocalDate getExpiryDate();
        Long getAvailableQuantity();
    }
    @Query(value="""
        select i.id as identityId,i.code as code,i.expiryDate as expiryDate,sum(t.quantity) as availableQuantity
        from StockTrace t join StockIdentity i on i.id=t.identityId
        where i.productId=:product and t.warehouse=:warehouse and (i.expiryDate is null or i.expiryDate >= :today)
        group by i.id,i.code,i.expiryDate having sum(t.quantity)>0
        order by case when i.expiryDate is null then 1 else 0 end, i.expiryDate asc, i.code asc, i.id asc
        """, countQuery="""
        select count(i) from StockIdentity i
        where i.productId=:product and (i.expiryDate is null or i.expiryDate >= :today)
            and (select coalesce(sum(t.quantity),0) from StockTrace t where t.identityId=i.id and t.warehouse=:warehouse)>0
        """)
    Page<AllocationBalance> availableToAllocate(@Param("product") long productId,@Param("warehouse") String warehouse,
        @Param("today") LocalDate today,Pageable pageable);

    java.util.Optional<StockTrace> findFirstByIdentityIdOrderByIdDesc(long identityId);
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
