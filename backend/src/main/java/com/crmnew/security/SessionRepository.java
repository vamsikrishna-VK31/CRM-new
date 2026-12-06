package com.crmnew.security;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface SessionRepository extends JpaRepository<CrmSession, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CrmSession s where s.id=:id")
    Optional<CrmSession> lock(@Param("id") String id);

    boolean existsByIdAndUsernameAndAccountVersionAndRevokedAtIsNullAndExpiresAtAfter(
            String id, String username, long accountVersion, Instant now);
}
