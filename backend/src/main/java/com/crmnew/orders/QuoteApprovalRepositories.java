package com.crmnew.orders;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;

interface QuoteApprovalPolicies extends JpaRepository<QuoteApprovalPolicy,Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select policy from QuoteApprovalPolicy policy where policy.id=1")
    Optional<QuoteApprovalPolicy> lockCurrent();
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select policy from QuoteApprovalPolicy policy where policy.id=1")
    Optional<QuoteApprovalPolicy> readCurrentLocked();
}
interface QuoteApprovals extends JpaRepository<QuoteApproval,Long> {
    Optional<QuoteApproval> findByOrderId(long orderId);
}

interface QuoteInitialApprovals extends JpaRepository<QuoteInitialApproval,Long> {
    Optional<QuoteInitialApproval> findByOrderIdAndQuoteVersionAndPolicyVersion(long orderId,long quoteVersion,long policyVersion);
}
