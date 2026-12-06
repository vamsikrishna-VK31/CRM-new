package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "crm_purchase_receipt")
class PurchaseReceipt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_id", nullable = false)
    PurchaseOrder order;
    @Column(nullable = false, unique = true, length = 80)
    String reference;
    @Column(nullable = false)
    Instant receivedAt;
    @Column(nullable = false, length = 120)
    String receivedBy;
    @OneToMany(mappedBy = "receipt")
    @OrderBy("id ASC")
    @org.hibernate.annotations.BatchSize(size = 25)
    List<PurchaseReceiptLine> lines = new ArrayList<>();
}
