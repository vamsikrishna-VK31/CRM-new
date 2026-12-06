package com.crmnew.purchasing;

import com.crmnew.catalog.Product;
import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "crm_purchase_line", uniqueConstraints = @UniqueConstraint(columnNames = {"purchase_order_id","product_id"}))
class PurchaseLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_id", nullable = false)
    PurchaseOrder order;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    Product product;
    @Column(name = "product_id", insertable = false, updatable = false)
    Long productId;
    @Column(nullable = false, length = 80)
    String sku;
    @Column(nullable = false, length = 180)
    String productName;
    @Column(nullable = false)
    long quantity;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal unitCost;
}
