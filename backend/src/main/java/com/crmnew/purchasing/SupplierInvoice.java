package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="crm_supplier_invoice", uniqueConstraints=@UniqueConstraint(columnNames={"vendor_id","reference"}),
       indexes=@Index(name="ix_supplier_invoice_order",columnList="purchase_order_id,id"))
class SupplierInvoice {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY)
    Long id;
    @Column(name="vendor_id",nullable=false)
    long vendorId;
    @Column(name="purchase_order_id",nullable=false)
    long orderId;
    @Column(nullable=false,length=80)
    String reference;
    @Column(nullable=false)
    LocalDate invoiceDate;
    @Column(nullable=false,precision=19,scale=2)
    BigDecimal taxableAmount;
    @Column(nullable=false,precision=19,scale=2)
    BigDecimal taxAmount;
    @Column(nullable=false,precision=19,scale=2)
    BigDecimal withholdingAmount;
    @Column(nullable=false)
    Instant recordedAt;
    @Column(nullable=false,length=120)
    String actor;
}
