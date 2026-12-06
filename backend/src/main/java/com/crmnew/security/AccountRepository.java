package com.crmnew.security;

import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;

interface AccountRepository extends JpaRepository<CrmAccount, Long> {
    Optional<CrmAccount> findByUsername(String username);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from CrmAccount a where a.id = :id")
    Optional<CrmAccount> lockById(long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from CrmAccount a where a.username = :username")
    Optional<CrmAccount> lockByUsername(String username);
}
