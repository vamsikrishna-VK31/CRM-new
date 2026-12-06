package com.crmnew.analytics;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name="crm_operating_disbursement")
class OperatingDisbursement {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long expenseId;
    @Column(nullable=false,unique=true,updatable=false,length=80) String reference;
    @Column(nullable=false,updatable=false) LocalDate paidDate;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal amount;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(nullable=false,updatable=false,length=120) String recordedBy;
}
