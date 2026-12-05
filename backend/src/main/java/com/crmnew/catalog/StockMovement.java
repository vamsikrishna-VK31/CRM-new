package com.crmnew.catalog;
import jakarta.persistence.*;
import java.time.Instant;
@Entity @Table(name="crm_stock_movement")
public class StockMovement {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(nullable=false) public Long productId;
 @Column(nullable=false,length=80) public String warehouse;
 @Column(nullable=false) public long quantity;
 @Column(nullable=false) public Instant recordedAt;
 @Column(nullable=false,length=180) public String reference;
 @Column(nullable=false,length=120) public String recordedBy;
}
