package com.crmnew.notifications;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name="crm_custom_workflow_run",uniqueConstraints=@UniqueConstraint(
        name="uq_custom_workflow_run",columnNames={"rule_id","trigger_type","subject_id","occurrence_date"}),
        indexes={@Index(name="ix_custom_workflow_run_inbox",columnList="recorded_at,id"),
        @Index(name="ix_custom_workflow_run_history",columnList="rule_id,id")})
class CustomWorkflowRun {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) long ruleId;
    @Column(nullable=false,updatable=false) long revision;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=24,updatable=false) WorkflowAlert.Type triggerType;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16,updatable=false) CustomWorkflow.Action actionType;
    @Column(nullable=false,length=100,updatable=false) String ruleName;
    @Column(nullable=false,updatable=false) long subjectId;
    @Column(nullable=false,updatable=false) LocalDate occurrenceDate;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(updatable=false) LocalDate dueDate;

    protected CustomWorkflowRun() {}
    CustomWorkflowRun(CustomWorkflow rule,long subjectId,LocalDate occurrenceDate,Instant now,LocalDate dueDate) {
        ruleId=rule.id; revision=rule.revision; triggerType=rule.triggerType; actionType=rule.actionType;
        ruleName=rule.name; this.subjectId=subjectId; this.occurrenceDate=occurrenceDate;
        recordedAt=now; this.dueDate=dueDate;
    }
}
