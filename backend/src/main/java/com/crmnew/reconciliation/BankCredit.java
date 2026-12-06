package com.crmnew.reconciliation;

import com.crmnew.sales.Payment;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "crm_bank_credit")
class BankCredit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Column(name = "bank_reference", nullable = false, unique = true, length = 100, updatable = false)
    String bankReference;
    @Version
    @org.hibernate.annotations.ColumnDefault("0")
    @Column(nullable=false) Long version;
    @Column(nullable = false, updatable = false) LocalDate creditDate;
    @Column(nullable = false, precision = 19, scale = 2, updatable = false) BigDecimal amount;
    @Column(nullable = false, updatable = false) Instant importedAt;
    @Column(nullable = false, length = 120, updatable = false) String importedBy;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id", unique = true)
    Payment payment;
    @Column(name = "payment_id", insertable = false, updatable = false) Long paymentId;
    Instant matchedAt;
    @Column(length = 120) String matchedBy;
}
