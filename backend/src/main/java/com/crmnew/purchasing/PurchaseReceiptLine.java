package com.crmnew.purchasing;

import jakarta.persistence.*;

@Entity
@Table(name = "crm_purchase_receipt_line", uniqueConstraints = @UniqueConstraint(columnNames = {"receipt_id", "purchase_line_id"}))
class PurchaseReceiptLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receipt_id", nullable = false)
    PurchaseReceipt receipt;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_line_id", nullable = false)
    PurchaseLine original;
    @Column(nullable = false)
    Long productId;
    @Column(nullable = false, length = 80)
    String sku;
    @Column(nullable = false, length = 180)
    String productName;
    @Column(nullable = false)
    long quantity;
    @Column(nullable = false, unique = true)
    Long movementId;
}
