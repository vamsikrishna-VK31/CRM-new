package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "crm_supplier_settlement")
class SupplierSettlementEntry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(name = "purchase_order_id", nullable = false, updatable = false)
    long orderId;
    @Column(nullable = false, updatable = false, unique = true, length = 80)
    String reference;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 12)
    SupplierSettlementService.Type type;
    @Column(nullable = false, updatable = false, precision = 19, scale = 2)
    BigDecimal amount;
    @Column(nullable = false, updatable = false)
    Instant recordedAt;
    @Column(nullable = false, updatable = false, length = 120)
    String actor;
}
