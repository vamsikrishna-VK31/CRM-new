package com.crmnew.reconciliation;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name="crm_payment_sandbox_run",indexes=@Index(
        name="ix_payment_sandbox_recent",columnList="created_at, request_id"))
class PaymentSandboxRun {
    enum Scenario { EXACT_SETTLEMENT, AMOUNT_MISMATCH, DUPLICATE_EVENT }
    enum Status { MATCHED, MISMATCH, DUPLICATE_IGNORED }

    @Id @Column(length=36, nullable=false, updatable=false)
    String requestId;
    @Enumerated(EnumType.STRING) @Column(length=32, nullable=false, updatable=false)
    Scenario scenario;
    @Enumerated(EnumType.STRING) @Column(length=32, nullable=false, updatable=false)
    Status status;
    @Column(length=48, nullable=false, updatable=false)
    String syntheticEventId;
    @Column(precision=19, scale=2, nullable=false, updatable=false)
    BigDecimal expectedAmount;
    @Column(precision=19, scale=2, nullable=false, updatable=false)
    BigDecimal reportedAmount;
    @Column(precision=19, scale=2, nullable=false, updatable=false)
    BigDecimal matchedAmount;
    @Column(nullable=false, updatable=false)
    int eventsSeen;
    @Column(nullable=false, updatable=false)
    Instant createdAt;
    @Column(length=80, nullable=false, updatable=false)
    String requestedBy;

    protected PaymentSandboxRun() {}
}
