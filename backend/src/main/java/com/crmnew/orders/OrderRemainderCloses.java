package com.crmnew.orders;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface OrderRemainderCloses extends JpaRepository<OrderRemainderClose,Long> {}

interface OrderRemainderCloseLines extends JpaRepository<OrderRemainderCloseLine,Long> {
    List<OrderRemainderCloseLine> findByOrderIdOrderByOrderLineIdAsc(long orderId);
}
