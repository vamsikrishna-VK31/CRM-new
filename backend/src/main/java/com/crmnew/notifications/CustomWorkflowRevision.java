package com.crmnew.notifications;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_custom_workflow_revision",uniqueConstraints=@UniqueConstraint(
        name="uq_custom_workflow_revision",columnNames={"rule_id","revision"}))
class CustomWorkflowRevision {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) long ruleId;
    @Column(nullable=false,updatable=false) long revision;
    @Column(nullable=false,length=100,updatable=false) String name;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=24,updatable=false) WorkflowAlert.Type triggerType;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=24,updatable=false) CustomWorkflow.Condition conditionType;
    @Column(length=24,updatable=false) String conditionValue;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16,updatable=false) CustomWorkflow.Action actionType;
    @Column(nullable=false,updatable=false) int advanceDays;
    @Column(nullable=false,updatable=false) boolean enabled;
    @Column(nullable=false,length=120,updatable=false) String changedBy;
    @Column(nullable=false,updatable=false) Instant changedAt;

    protected CustomWorkflowRevision() {}
    CustomWorkflowRevision(CustomWorkflow rule) {
        ruleId=rule.id; revision=rule.revision; name=rule.name; triggerType=rule.triggerType;
        conditionType=rule.conditionType; conditionValue=rule.conditionValue; actionType=rule.actionType;
        advanceDays=rule.advanceDays; enabled=rule.enabled; changedBy=rule.changedBy; changedAt=rule.changedAt;
    }
}
