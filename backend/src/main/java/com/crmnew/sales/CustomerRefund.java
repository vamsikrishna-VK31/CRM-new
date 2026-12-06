package com.crmnew.sales;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name="crm_customer_refund")
class CustomerRefund {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long paymentId;
    @Column(nullable=false,updatable=false) Long saleId;
    @Column(nullable=false,updatable=false,unique=true,length=80) String reference;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal amount;
    @Column(nullable=false,updatable=false,length=500) String reason;
    @Column(nullable=false,updatable=false) LocalDate actualDate;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(nullable=false,updatable=false,length=120) String recordedBy;
}
