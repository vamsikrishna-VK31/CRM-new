package com.crmnew.catalog;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.*;
public interface StockMovementRepository extends JpaRepository<StockMovement,Long>{
 @Query("select coalesce(sum(m.quantity),0) from StockMovement m where m.productId=:id and m.warehouse=:warehouse") long balance(@Param("id") long id,@Param("warehouse") String warehouse);
 @Query("select coalesce(sum(m.quantity),0) from StockMovement m where m.productId=:id") long total(@Param("id") long id);
 Page<StockMovement> findByProductId(Long productId,Pageable pageable);
}
