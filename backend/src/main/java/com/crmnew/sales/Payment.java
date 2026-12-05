package com.crmnew.sales;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
@Entity @Table(name="crm_sale_payment")
public class Payment {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(nullable=false,unique=true,length=80) public String reference;
 @Column(nullable=false) public Long saleId;
 @Column(nullable=false,precision=19,scale=2) public BigDecimal amount;
 @Enumerated(EnumType.STRING) @Column(nullable=false) public Method method;
 @Column(nullable=false) public Instant recordedAt;
 @Column(nullable=false) public String recordedBy;
 public enum Method { CASH,UPI,BANK_TRANSFER,CREDIT_CARD }
}
