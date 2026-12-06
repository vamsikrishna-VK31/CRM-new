package com.crmnew.orders;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "crm_order")
public class SalesOrder {
    public enum State { QUOTATION, APPROVED, ORDERED, DELIVERED, CANCELLED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Version Long version;
    @Column(name = "customer_id", nullable = false, updatable = false) Long customerId;
    @Column(nullable = false, length = 80, updatable = false) String warehouse;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16) State state;
    @Column(nullable = false, precision = 19, scale = 2, updatable = false) BigDecimal subtotal;
    @Column(nullable = false, precision = 19, scale = 2, updatable = false) BigDecimal tax;
    @Column(nullable = false, precision = 19, scale = 2, updatable = false) BigDecimal total;
    @Column(name = "created_at", nullable = false, updatable = false) Instant createdAt;
    @Column(name = "updated_at", nullable = false) Instant updatedAt;
    @Column(name = "created_by", nullable = false, length = 120, updatable = false) String createdBy;
    @Column(name = "updated_by", nullable = false, length = 120) String updatedBy;
    protected SalesOrder() {}
}
