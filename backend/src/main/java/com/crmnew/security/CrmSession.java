package com.crmnew.security;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_auth_session")
class CrmSession {
    @Id @Column(length = 36) String id;
    @Column(nullable = false, length = 80) String username;
    @Column(nullable = false) long accountVersion;
    @Column(nullable = false, length = 64) String refreshHash;
    @Column(length = 64) String previousHash;
    @Column(nullable = false) Instant expiresAt;
    @Column(nullable = false) Instant rotatedAt;
    Instant revokedAt;
    @Column(length = 64) String sandboxRevision;
}
