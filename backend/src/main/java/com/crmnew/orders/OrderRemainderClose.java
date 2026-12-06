package com.crmnew.orders;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name="crm_order_remainder_close")
class OrderRemainderClose {
    @Id Long orderId;
    @Column(nullable=false,updatable=false) long reviewedVersion;
    @Column(nullable=false,updatable=false,length=500) String reason;
    @Column(nullable=false,updatable=false) Instant closedAt;
    @Column(nullable=false,updatable=false,length=120) String closedBy;
}

@Entity
@Table(name="crm_order_remainder_close_line")
class OrderRemainderCloseLine {
    @Id Long orderLineId;
    @Column(nullable=false,updatable=false) Long orderId;
    @Column(nullable=false,updatable=false) long quantity;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal discount;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal subtotal;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal tax;
}
