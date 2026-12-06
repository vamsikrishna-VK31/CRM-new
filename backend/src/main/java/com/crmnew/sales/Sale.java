package com.crmnew.sales;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
@Entity @Table(name="crm_sale")
public class Sale {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Version public Long version;
 @Column(nullable=false,unique=true,length=80,updatable=false) public String reference;
 @Column(nullable=false,updatable=false) public Long customerId,productId;
 @Column(nullable=false,length=80,updatable=false) public String warehouse;
 @Column(nullable=false,updatable=false) public long quantity;
 @Column(nullable=false,precision=19,scale=2,updatable=false) public BigDecimal unitPrice,unitCost,subtotal,tax,total;
 @Column(nullable=false,precision=19,scale=2) public BigDecimal paid;
 @org.hibernate.annotations.ColumnDefault("0")
 @Column(nullable=false,precision=19,scale=2) public BigDecimal credited=BigDecimal.ZERO;
 @org.hibernate.annotations.ColumnDefault("0")
 @Column(nullable=false,precision=19,scale=2,updatable=false) public BigDecimal discount=BigDecimal.ZERO;
 @Column(nullable=false,updatable=false) public Instant postedAt;
 @Column(nullable=false,updatable=false) public String postedBy;
}
