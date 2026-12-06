package com.crmnew.orders;

import com.crmnew.security.AccountRole;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name="crm_quote_initial_approval",uniqueConstraints=
        @UniqueConstraint(columnNames={"order_id","quote_version","policy_version"}))
class QuoteInitialApproval {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long orderId;
    @Column(nullable=false,updatable=false) long quoteVersion;
    @Column(nullable=false,updatable=false) int revisionNumber;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal reviewedTotal;
    @Column(nullable=false,updatable=false) long policyVersion;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal escalationThreshold;
    @Column(nullable=false,updatable=false) boolean separateDuties;
    @Column(nullable=false,updatable=false) Instant reviewedAt;
    @Column(nullable=false,updatable=false,length=120) String reviewedBy;
    @Enumerated(EnumType.STRING) @Column(nullable=false,updatable=false,length=24) AccountRole reviewerRole;
}
