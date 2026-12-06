package com.crmnew.purchase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
@Entity @Table(name="crm_purchase")
public class Purchase {
 public enum Status {ORDERED,RECEIVED,CANCELLED}
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Version public Long version;
 @Column(nullable=false,unique=true,length=80) public String reference;
 @Column(nullable=false) public Long vendorId,productId;
 @Column(nullable=false,length=80) public String warehouse;
 public long quantity;
 @Column(nullable=false,precision=19,scale=2) public BigDecimal unitCost,total,paid;
 @Enumerated(EnumType.STRING) @Column(nullable=false) public Status status;
 @Column(nullable=false) public Instant orderedAt;
 public Instant receivedAt;
 @Column(nullable=false) public String orderedBy;
 public String receivedBy;
}
