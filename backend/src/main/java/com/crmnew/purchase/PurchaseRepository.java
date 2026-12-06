package com.crmnew.purchase;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
public interface PurchaseRepository extends JpaRepository<Purchase,Long>{
 @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select p from Purchase p where p.id=:id") Optional<Purchase> lockById(@Param("id") long id);
}
