package com.crmnew.tracking;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "crm_stock_identity", uniqueConstraints = @UniqueConstraint(columnNames = {"product_id", "code"}))
class StockIdentity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(nullable = false)
    Long productId;
    @Column(nullable = false, length = 80)
    String code;
    LocalDate expiryDate;
    @Column(nullable = false)
    Instant registeredAt;
    @Column(nullable = false, length = 120)
    String registeredBy;
}
