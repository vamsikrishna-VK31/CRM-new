package com.crmnew.salesreturns;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

/** Immutable internal credit and stock-receipt evidence for one original posted sale line. */
@Entity
@Table(name = "crm_sales_return", uniqueConstraints = @UniqueConstraint(name="uq_crm_sales_return_reference", columnNames="reference"))
public class SalesReturn {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false, updatable=false, length=80) String reference;
    @Column(name="sale_id", nullable=false, updatable=false) Long saleId;
    @Column(name="product_id", nullable=false, updatable=false) Long productId;
    @Column(nullable=false, updatable=false, length=80) String warehouse;
    @Column(nullable=false, updatable=false) long quantity;
    @Column(nullable=false, updatable=false, precision=19, scale=2) BigDecimal subtotal;
    @Column(nullable=false, updatable=false, precision=19, scale=2) BigDecimal tax;
    @Column(nullable=false, updatable=false, precision=19, scale=2) BigDecimal total;
    @Column(name="product_cost", nullable=false, updatable=false, precision=19, scale=2) BigDecimal productCost;
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.ColumnDefault("'SELLABLE'")
    @Column(nullable=false,updatable=false,length=20) SalesReturnService.Disposition disposition=SalesReturnService.Disposition.SELLABLE;
    @Column(nullable=false, updatable=false, length=500) String reason;
    @Column(name="recorded_at", nullable=false, updatable=false) Instant recordedAt;
    @Column(name="recorded_by", nullable=false, updatable=false, length=120) String recordedBy;
    protected SalesReturn() {}
}
