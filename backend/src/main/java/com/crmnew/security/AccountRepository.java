package com.crmnew.security;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface AccountRepository extends JpaRepository<CrmAccount, Long> {
    Optional<CrmAccount> findByUsername(String username);
}
