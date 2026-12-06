package com.crmnew.notifications;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_workflow_rule")
class WorkflowRule {
    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "rule_type", length = 24)
    WorkflowAlert.Type type;
    @Column(nullable = false) boolean enabled;
    @Column(nullable = false) int advanceDays;
    @Column(nullable = false) long revision;
    @Column(nullable = false, length = 120) String changedBy;
    @Column(nullable = false) Instant changedAt;
}
