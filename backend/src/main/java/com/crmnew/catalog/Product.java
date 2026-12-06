package com.crmnew.catalog;
import jakarta.persistence.*;
import java.math.BigDecimal;
@Entity @Table(name="crm_product")
public class Product {
 public enum TrackingMode { NONE, LOT, SERIAL }
 @Enumerated(EnumType.STRING) @Column(nullable=false,length=12) public TrackingMode trackingMode=TrackingMode.NONE;
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Version public Long version;
 @Column(nullable=false,unique=true,length=80) public String sku;
 @Column(nullable=false,length=180) public String name;
 @Column(unique=true,length=80) public String barcode;
 public String category,brand,imageUrl;
 @Column(nullable=false,precision=19,scale=2) public BigDecimal unitPrice,unitCost;
 @Column(nullable=false,precision=5,scale=2) public BigDecimal taxRate;
 public long reorderLevel;
 public boolean active=true;
}
