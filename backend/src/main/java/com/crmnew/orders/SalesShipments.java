package com.crmnew.orders;

import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface SalesShipments extends JpaRepository<SalesShipment,Long> {
    Optional<SalesShipment> findByOrderIdAndReference(long orderId,String reference);
    Page<SalesShipment> findByOrderIdOrderByIdDesc(long orderId,Pageable pageable);
}
interface SalesShipmentLines extends JpaRepository<SalesShipmentLine,Long> {
    interface Shipped { Long getLineId(); Long getQuantity(); }
    @Query("""
        select l.orderLineId as lineId,sum(l.quantity) as quantity from SalesShipmentLine l
        where l.orderLineId in :ids group by l.orderLineId
        """)
    List<Shipped> totals(@Param("ids") Collection<Long> ids);
    List<SalesShipmentLine> findByShipmentIdInOrderByIdAsc(Collection<Long> ids);
}
