package com.crmnew.tracking;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_stock_trace")
class StockTrace {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(nullable = false)
    Long identityId;
    @Column(nullable = false, unique = true)
    Long ledgerId;
    @Column(nullable = false, length = 80)
    String warehouse;
    @Column(nullable = false)
    long quantity;
    @Column(nullable = false, length = 80)
    String reference;
    @Column(nullable = false)
    Instant recordedAt;
}
