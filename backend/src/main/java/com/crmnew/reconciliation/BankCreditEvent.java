package com.crmnew.reconciliation;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_bank_credit_event",uniqueConstraints=@UniqueConstraint(columnNames={"credit_id","credit_version"}))
class BankCreditEvent {
    enum Action { LINK, UNLINK }
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) long creditId;
    @Column(nullable=false,updatable=false) long creditVersion;
    @Column(nullable=false,updatable=false) long paymentId;
    @Enumerated(EnumType.STRING) @Column(nullable=false,updatable=false,length=10) Action action;
    @Column(updatable=false,length=500) String reason;
    @Column(nullable=false,updatable=false,length=120) String actor;
    @Column(nullable=false,updatable=false) Instant eventAt;
}
