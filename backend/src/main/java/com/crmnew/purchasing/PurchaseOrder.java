package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "crm_purchase_order")
class PurchaseOrder {
    enum Status { DRAFT, ORDERED, PARTIAL, RECEIVED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Version
    Long version;
    @Column(nullable = false, unique = true, length = 80)
    String reference;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vendor_id", nullable = false)
    Vendor vendor;
    @Column(nullable = false, length = 80)
    String warehouse;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    Status status;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal subtotal;
    @Column(nullable = false)
    Instant createdAt;
    Instant orderedAt;
    Instant receivedAt;
    @Column(nullable = false, length = 120)
    String createdBy;
    @Column(length = 120)
    String receivedBy;
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    List<PurchaseLine> lines = new ArrayList<>();
}
