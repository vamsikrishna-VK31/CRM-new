package com.crmnew.orders;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "crm_order_line", uniqueConstraints = {
        @UniqueConstraint(name = "uq_crm_order_line_number", columnNames = {"order_id","line_number"}),
        @UniqueConstraint(name = "uq_crm_order_line_product", columnNames = {"order_id","product_id"}),
        @UniqueConstraint(name = "uq_crm_order_line_posted_sale", columnNames = "posted_sale_id")
})
public class SalesOrderLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Column(name = "order_id", nullable = false, updatable = false) Long orderId;
    @Column(name = "line_number", nullable = false, updatable = false) int lineNumber;
    @Column(name = "product_id", nullable = false, updatable = false) Long productId;
    @Column(nullable = false, length = 80, updatable = false) String sku;
    @Column(name = "product_name", nullable = false, length = 180, updatable = false) String productName;
    @Column(nullable = false, updatable = false) long quantity;
    @Column(name = "unit_price", precision = 19, scale = 2, nullable = false, updatable = false) BigDecimal unitPrice;
    @Column(name = "unit_cost", precision = 19, scale = 2, nullable = false, updatable = false) BigDecimal unitCost;
    @Column(name = "tax_rate", precision = 5, scale = 2, nullable = false, updatable = false) BigDecimal taxRate;
    @org.hibernate.annotations.ColumnDefault("0")
    @Column(precision = 19, scale = 2, nullable = false, updatable = false) BigDecimal discount=BigDecimal.ZERO;
    @Column(precision = 19, scale = 2, nullable = false, updatable = false) BigDecimal subtotal;
    @Column(precision = 19, scale = 2, nullable = false, updatable = false) BigDecimal tax;
    @Column(precision = 19, scale = 2, nullable = false, updatable = false) BigDecimal total;
    @Column(name = "posted_sale_id") Long postedSaleId;
    protected SalesOrderLine() {}
}
