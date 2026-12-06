package com.crmnew.orders;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "crm_order")
public class SalesOrder {
    public enum State { QUOTATION, APPROVED, ORDERED, PARTIAL, DELIVERED, SHORT_CLOSED, CANCELLED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Version Long version;
    @org.hibernate.annotations.ColumnDefault("1")
    @Column(name="revision_number", nullable=false) int revisionNumber=1;
    @Column(name = "customer_id", nullable = false) Long customerId;
    @Column(nullable = false, length = 80) String warehouse;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16) State state;
    @Column(nullable = false, precision = 19, scale = 2) BigDecimal subtotal;
    @Column(nullable = false, precision = 19, scale = 2) BigDecimal tax;
    @Column(nullable = false, precision = 19, scale = 2) BigDecimal total;
    @Column(name = "created_at", nullable = false, updatable = false) Instant createdAt;
    @Column(name = "updated_at", nullable = false) Instant updatedAt;
    @Column(name = "created_by", nullable = false, length = 120, updatable = false) String createdBy;
    @Column(name = "updated_by", nullable = false, length = 120) String updatedBy;
    protected SalesOrder() {}
}
