package com.crmnew.sales;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
public interface SaleRepository extends JpaRepository<Sale,Long>{
 @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from Sale s where s.id=:id") Optional<Sale> lockById(@Param("id") long id);
}
