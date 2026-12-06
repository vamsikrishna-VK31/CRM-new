package com.crmnew.sales;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
@Entity @Table(name="crm_sale")
public class Sale {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Version public Long version;
 @Column(nullable=false,unique=true,length=80) public String reference;
 @Column(nullable=false) public Long customerId,productId;
 @Column(nullable=false,length=80) public String warehouse;
 public long quantity;
 @Column(nullable=false,precision=19,scale=2) public BigDecimal unitPrice,unitCost,subtotal,tax,total,paid;
 @org.hibernate.annotations.ColumnDefault("0")
 @Column(nullable=false,precision=19,scale=2) public BigDecimal credited=BigDecimal.ZERO;
 @Column(nullable=false) public Instant postedAt;
 @Column(nullable=false) public String postedBy;
}
