package com.crmnew.purchasing;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="crm_supplier_debit_match", uniqueConstraints=@UniqueConstraint(columnNames={"account_alias","bank_reference"}))
class SupplierDebitMatch {
    @Id @Column(length=80)
    String settlementReference;
    @Column(nullable=false,length=40)
    String accountAlias;
    @Column(nullable=false,length=80)
    String bankReference;
    @Column(nullable=false)
    LocalDate debitDate;
    @Column(nullable=false,precision=19,scale=2)
    BigDecimal amount;
    @Column(nullable=false)
    Instant recordedAt;
    @Column(nullable=false,length=120)
    String actor;
}
