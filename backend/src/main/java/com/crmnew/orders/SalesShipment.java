package com.crmnew.orders;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name="crm_sales_shipment",uniqueConstraints=@UniqueConstraint(columnNames={"order_id","reference"}))
class SalesShipment {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long orderId;
    @Column(nullable=false,updatable=false,length=80) String reference;
    @Column(nullable=false,updatable=false,length=64) String fingerprint;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(nullable=false,updatable=false,length=120) String recordedBy;
}

@Entity
@Table(name="crm_sales_shipment_line",uniqueConstraints=@UniqueConstraint(columnNames={"shipment_id","order_line_id"}))
class SalesShipmentLine {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long shipmentId;
    @Column(nullable=false,updatable=false) Long orderLineId;
    @Column(nullable=false,unique=true,updatable=false) Long saleId;
    @Column(nullable=false,updatable=false) long quantity;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal discount;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal subtotal;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal tax;
}
