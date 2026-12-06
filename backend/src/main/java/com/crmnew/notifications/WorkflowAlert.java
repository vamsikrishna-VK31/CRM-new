package com.crmnew.notifications;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name="crm_workflow_alert",uniqueConstraints=@UniqueConstraint(name="uq_workflow_alert_occurrence",
        columnNames={"workspace_key","alert_type","subject_id","occurrence_date"}))
class WorkflowAlert {
    enum Type { TASK_DUE, LEAD_FOLLOWUP, NEW_CUSTOMER, NEW_ORDER }
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(name="workspace_key",nullable=false,length=40,updatable=false) String workspaceKey;
    @Enumerated(EnumType.STRING) @Column(name="alert_type",nullable=false,length=24,updatable=false) Type type;
    @Column(name="subject_id",nullable=false,updatable=false) Long subjectId;
    @Column(name="occurrence_date",nullable=false,updatable=false) LocalDate occurrenceDate;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(nullable=false,length=80,updatable=false) String processedBy;
    @Column(length=120,updatable=false) String sourceActor;
}
