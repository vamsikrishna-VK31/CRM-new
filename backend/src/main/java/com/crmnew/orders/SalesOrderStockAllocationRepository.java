package com.crmnew.orders;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SalesOrderStockAllocationRepository extends JpaRepository<SalesOrderStockAllocation,Long> {
    List<SalesOrderStockAllocation> findByOrderLineIdInOrderByIdAsc(Collection<Long> orderLineIds);
}
