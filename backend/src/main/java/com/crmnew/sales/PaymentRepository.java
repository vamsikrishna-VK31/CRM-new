package com.crmnew.sales;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.*;
public interface PaymentRepository extends JpaRepository<Payment,Long>{
 java.util.Optional<Payment> findByReference(String reference);
 Page<Payment> findBySaleId(Long saleId,Pageable page);
}
