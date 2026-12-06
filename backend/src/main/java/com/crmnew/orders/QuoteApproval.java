package com.crmnew.orders;

import com.crmnew.security.AccountRole;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name="crm_quote_approval")
class QuoteApproval {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(unique=true,nullable=false,updatable=false) Long orderId;
    @Column(updatable=false) Long initialApprovalId;
    @Column(nullable=false,updatable=false) long quoteVersion;
    @Column(nullable=false,updatable=false) int revisionNumber;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal approvedTotal;
    @Column(nullable=false,updatable=false) long policyVersion;
    @Column(updatable=false,precision=19,scale=2) BigDecimal escalationThreshold;
    @Column(nullable=false,updatable=false) boolean separateDuties;
    @Column(nullable=false,updatable=false) Instant approvedAt;
    @Column(nullable=false,updatable=false,length=120) String approvedBy;
    @Enumerated(EnumType.STRING) @Column(nullable=false,updatable=false,length=24) AccountRole approverRole;
}
