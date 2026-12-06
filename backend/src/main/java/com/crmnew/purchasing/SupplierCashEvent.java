package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "crm_supplier_cash_event", indexes = @Index(name = "ix_supplier_cash_event_kind", columnList = "kind,recorded_at,reference"))
class SupplierCashEvent {
    enum Kind { PAYMENT, REFUND, BATCH }

    @Id @Column(length = 80)
    String reference;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    Kind kind;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal amount;
    @Column(nullable = false)
    Instant recordedAt;
    @Column(nullable = false, length = 120)
    String actor;
}
