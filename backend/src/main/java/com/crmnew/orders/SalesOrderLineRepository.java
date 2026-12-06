package com.crmnew.orders;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface SalesOrderLineRepository extends JpaRepository<SalesOrderLine, Long> {
    List<SalesOrderLine> findByOrderIdOrderByLineNumberAsc(Long orderId);
}
