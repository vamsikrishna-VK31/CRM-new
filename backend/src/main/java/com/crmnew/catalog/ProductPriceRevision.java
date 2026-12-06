package com.crmnew.catalog;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

@Immutable
@Entity
@Table(name="crm_product_price_revision", uniqueConstraints=@UniqueConstraint(
    name="uq_product_price_revision_version", columnNames={"product_id","product_version"}))
class ProductPriceRevision {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false) long productId;
    @Column(nullable=false) long productVersion;
    @Column(nullable=false,precision=19,scale=2) BigDecimal previousPrice;
    @Column(nullable=false,precision=19,scale=2) BigDecimal newPrice;
    @Column(nullable=false,precision=19,scale=2) BigDecimal previousCost;
    @Column(nullable=false,precision=19,scale=2) BigDecimal newCost;
    @Column(nullable=false,precision=5,scale=2) BigDecimal previousTax;
    @Column(nullable=false,precision=5,scale=2) BigDecimal newTax;
    @Column(nullable=false) Instant recordedAt;
    @Column(nullable=false,length=100) String recordedBy;

    protected ProductPriceRevision() {}

    ProductPriceRevision(Product product, BigDecimal previousPrice, BigDecimal previousCost,
                         BigDecimal previousTax, String actor) {
        this.productId=product.id;
        this.productVersion=product.version;
        this.previousPrice=previousPrice;
        this.previousCost=previousCost;
        this.previousTax=previousTax;
        newPrice=product.unitPrice;
        newCost=product.unitCost;
        newTax=product.taxRate;
        recordedAt=Instant.now();
        recordedBy=actor;
    }
}
