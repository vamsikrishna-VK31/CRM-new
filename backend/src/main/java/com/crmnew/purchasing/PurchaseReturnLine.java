package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "crm_purchase_return_line", uniqueConstraints = @UniqueConstraint(columnNames = {"purchase_return_id", "purchase_line_id"}))
class PurchaseReturnLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_return_id", nullable = false)
    PurchaseReturn returnRecord;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_line_id", nullable = false)
    PurchaseLine purchaseLine;
    @Column(nullable = false)
    Long productId;
    @Column(nullable = false, length = 80)
    String sku;
    @Column(nullable = false, length = 180)
    String productName;
    @Column(nullable = false)
    long quantity;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal unitCost;
    @OneToMany(mappedBy="line")
    @OrderBy("id")
    @org.hibernate.annotations.BatchSize(size=25)
    List<PurchaseReturnAllocation> receipts=new ArrayList<>();
}
