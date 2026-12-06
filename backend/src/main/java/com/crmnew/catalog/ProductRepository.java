package com.crmnew.catalog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;
public interface ProductRepository extends JpaRepository<Product,Long>{
 String STOCK = "(select coalesce(sum(m.quantity),0) from StockMovement m where m.productId=p.id)";
 String FILTER = """
     from Product p
     where (:pattern = '' or lower(p.sku) like :pattern escape '!'
            or lower(p.name) like :pattern escape '!' or lower(p.barcode) like :pattern escape '!')
       and (:category = '' or lower(trim(p.category)) = :category)
       and (:brand = '' or lower(trim(p.brand)) = :brand)
       and (:state = 'ALL' or (:state = 'INACTIVE' and p.active=false)
            or (p.active=true and (
     """ + "(:state = 'OUT_OF_STOCK' and " + STOCK + "<=0) or " +
            "(:state = 'LOW_STOCK' and " + STOCK + ">0 and " + STOCK + "<=p.reorderLevel) or " +
            "(:state = 'IN_STOCK' and " + STOCK + ">p.reorderLevel))))";

 @Query(value="select p "+FILTER,countQuery="select count(p.id) "+FILTER)
 Page<Product> filter(String pattern,String category,String brand,String state,Pageable pageable);

 @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select p from Product p where p.id=:id") Optional<Product> lockById(@Param("id") long id);
 long countByActiveTrue();
}
