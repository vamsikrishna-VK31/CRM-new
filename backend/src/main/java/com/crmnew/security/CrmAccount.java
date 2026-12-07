package com.crmnew.security;

import jakarta.persistence.*;

@Entity
@Table(name = "crm_account")
class CrmAccount {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Version long version;
    @org.hibernate.annotations.ColumnDefault("0")
    @Column(nullable=false) long securityRevision;
    @Column(nullable = false, unique = true, length = 80) String username;
    @Column(nullable = false, length = 100) String passwordHash;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) AccountRole role;
    @Column(name = "custom_role_id") Long customRoleId;
    @Column(nullable = false) boolean enabled;
}
