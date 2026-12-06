package com.crmnew.security;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;

@Entity
@Table(name="crm_account_protection")
class AccountProtection {
    @Id Long accountId;
    @Column(length=64) String resetHash;
    Instant resetExpires;
    Long resetVersion;
    @Column(length=128) String authenticatorSecret;
    Long lastStep;
    @Column(length=128) String pendingSecret;
    Instant pendingExpires;
    Long pendingVersion;

    void clearReset(){ resetHash=null; resetExpires=null; resetVersion=null; }
    void clearPending(){ pendingSecret=null; pendingExpires=null; pendingVersion=null; }
}

interface AccountProtections extends JpaRepository<AccountProtection,Long> {}
