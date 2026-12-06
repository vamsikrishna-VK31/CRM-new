package com.crmnew.tracking;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_stock_count")
class StockCount {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(nullable = false, unique = true, length = 80)
    String reference;
    @Column(nullable = false)
    Long productId;
    @Column(nullable = false, length = 80)
    String warehouse;
    @Column(updatable=false)
    Long identityId;
    @Column(updatable=false)
    Long reviewedTraceId;
    @Column(nullable = false)
    long expectedQuantity;
    @Column(nullable = false)
    long countedQuantity;
    @Column(nullable = false, length = 500)
    String reason;
    @Column(unique = true)
    Long ledgerId;
    @Column(nullable = false)
    Instant recordedAt;
    @Column(nullable = false, length = 120)
    String recordedBy;
}
