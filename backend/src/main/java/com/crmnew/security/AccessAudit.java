package com.crmnew.security;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_access_audit")
class AccessAudit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Column(nullable = false, length = 80) String actor;
    @Column(nullable = false, length = 80) String subject;
    @Column(nullable = false, length = 32) String action;
    @Column(nullable = false, length = 120) String detail;
    @Column(nullable = false) Instant recordedAt;
}
