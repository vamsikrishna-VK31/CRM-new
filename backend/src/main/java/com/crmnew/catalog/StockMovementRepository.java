package com.crmnew.catalog;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.*;
public interface StockMovementRepository extends JpaRepository<StockMovement,Long>{
 @Query("select coalesce(sum(m.quantity),0) from StockMovement m where m.productId=:id and m.warehouse=:warehouse") long balance(@Param("id") long id,@Param("warehouse") String warehouse);
 @Query("select coalesce(sum(m.quantity),0) from StockMovement m where m.productId=:id") long total(@Param("id") long id);
 @Query("select m.productId as productId, sum(m.quantity) as quantity from StockMovement m where m.productId in :ids group by m.productId")
 java.util.List<Total> totals(@Param("ids") java.util.Collection<Long> ids);
 @Query("select m.warehouse as warehouse, sum(m.quantity) as quantity from StockMovement m where m.productId=:id group by m.warehouse having sum(m.quantity)<>0")
 java.util.List<WarehouseBalance> nonzeroWarehouseBalances(@Param("id") long id);
 interface WarehouseBalance { String getWarehouse(); Long getQuantity(); }
 interface Total { Long getProductId(); Long getQuantity(); }
 Page<StockMovement> findByProductId(Long productId,Pageable pageable);
}
