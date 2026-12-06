package com.crmnew.security;

import jakarta.persistence.*;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

@Entity
@Table(name="crm_sso_sandbox_identity", uniqueConstraints={
    @UniqueConstraint(name="uq_sso_sandbox_external",columnNames={"issuer","subject_hash"}),
    @UniqueConstraint(name="uq_sso_sandbox_local",columnNames={"issuer","account_id"})
})
class SsoSandboxIdentity {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,length=255) String issuer;
    @Column(name="subject_hash",nullable=false,length=64) String subjectHash;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="account_id",nullable=false) CrmAccount account;
}

interface SsoSandboxIdentities extends JpaRepository<SsoSandboxIdentity,Long> {
    @Query("select i.account.id from SsoSandboxIdentity i where i.issuer=:issuer and i.subjectHash=:subjectHash")
    Optional<Long> linkedAccount(String issuer, String subjectHash);
    @Query("select i from SsoSandboxIdentity i where i.issuer=:issuer and i.account.id=:id")
    Optional<SsoSandboxIdentity> linkForAccount(String issuer, long id);
}
