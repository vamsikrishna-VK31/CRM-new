package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "crm_purchase_return")
class PurchaseReturn {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(nullable = false, unique = true, length = 80)
    String reference;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_id", nullable = false)
    PurchaseOrder order;
    @Column(nullable = false, length = 500)
    String reason;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal subtotal;
    @Column(nullable = false)
    Instant recordedAt;
    @Column(nullable = false, length = 120)
    String recordedBy;
    @OneToMany(mappedBy = "returnRecord", cascade = CascadeType.PERSIST)
    @OrderBy("id")
    @org.hibernate.annotations.BatchSize(size = 25)
    List<PurchaseReturnLine> lines = new ArrayList<>();
}
