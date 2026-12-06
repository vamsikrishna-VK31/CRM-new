package com.crmnew.staff;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_staff_assignment_history",
    uniqueConstraints=@UniqueConstraint(name="uq_staff_history_epoch",columnNames={"assignment_id","released_version"}),
    indexes=@Index(name="ix_staff_history_employee_release",columnList="employee_id,released_at,id"))
class StaffAssignmentHistory {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long assignmentId;
    @Column(nullable=false,updatable=false) Long releasedVersion;
    @Column(nullable=false,updatable=false) Long employeeId;
    @Enumerated(EnumType.STRING)
    @Column(nullable=false,updatable=false,length=12) StaffAssignment.Kind targetKind;
    @Column(nullable=false,updatable=false) Long targetId;
    @Column(updatable=false,length=180) String sourceLabel;
    @Column(updatable=false,length=24) String releaseState;
    @Column(nullable=false,updatable=false) Instant assignedAt;
    @Column(nullable=false,updatable=false,length=120) String assignedBy;
    @Column(nullable=false,updatable=false) Instant releasedAt;
    @Column(nullable=false,updatable=false,length=120) String releasedBy;
}
