package com.crmnew.security;

import org.springframework.data.jpa.repository.JpaRepository;

interface AccessAuditRepository extends JpaRepository<AccessAudit, Long> {}
