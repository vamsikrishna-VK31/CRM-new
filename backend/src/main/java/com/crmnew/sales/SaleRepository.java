package com.crmnew.sales;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.math.BigDecimal;
import java.time.Instant;
public interface SaleRepository extends JpaRepository<Sale,Long>{
 @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from Sale s where s.id=:id") Optional<Sale> lockById(@Param("id") long id);
 @Query("select coalesce(sum(s.subtotal),0) from Sale s") BigDecimal revenue();
 @Query("select coalesce(sum(s.total-s.paid),0) from Sale s") BigDecimal receivables();
 @Query("select coalesce(sum(s.subtotal-s.unitCost*s.quantity),0) from Sale s") BigDecimal grossProfit();
 @Query("select coalesce(sum(s.subtotal),0) from Sale s where s.postedAt>=:start and s.postedAt<:end") BigDecimal revenueBetween(@Param("start") Instant start,@Param("end") Instant end);
}
