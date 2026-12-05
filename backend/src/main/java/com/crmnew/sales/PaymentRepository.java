package com.crmnew.sales;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.*;
public interface PaymentRepository extends JpaRepository<Payment,Long>{
 Page<Payment> findBySaleId(Long saleId,Pageable page);
}
