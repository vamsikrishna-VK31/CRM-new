package com.crmnew.sales;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CustomerRefundRepository extends JpaRepository<CustomerRefund,Long> {
    Optional<CustomerRefund> findByReference(String reference);
    Page<CustomerRefund> findByPaymentId(long id,Pageable pageable);
    @Query("select coalesce(sum(r.amount),0) from CustomerRefund r where r.paymentId=:id")
    BigDecimal refunded(long id);
}
