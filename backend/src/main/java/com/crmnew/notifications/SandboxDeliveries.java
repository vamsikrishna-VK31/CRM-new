package com.crmnew.notifications;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

interface SandboxDeliveries extends JpaRepository<SandboxDelivery, UUID> {
    List<SandboxDelivery> findTop50ByOrderByCreatedAtDescRequestIdDesc();

    /** A single conditional write makes concurrent or duplicated retry requests safe. */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query("""
        update SandboxDelivery d
        set d.status=:delivered, d.attempts=2,
            d.updatedAt=case when d.updatedAt > :now then d.updatedAt else :now end,
            d.lastAttemptBy=:actor
        where d.requestId=:id and d.status=:pending
        """)
    int completeRetry(UUID id, SandboxDelivery.State pending, SandboxDelivery.State delivered,
                      Instant now, String actor);
}
