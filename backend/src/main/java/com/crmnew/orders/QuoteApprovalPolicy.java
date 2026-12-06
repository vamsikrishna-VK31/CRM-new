package com.crmnew.orders;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name="crm_quote_approval_policy")
class QuoteApprovalPolicy {
    @Id Long id;
    @Column(nullable=false) long version;
    @Column(precision=19,scale=2) BigDecimal escalationThreshold;
    @Column(nullable=false) boolean separateDuties;
    @Column(nullable=false) boolean multiStage;
    Instant changedAt;
    @Column(length=120) String changedBy;
}
