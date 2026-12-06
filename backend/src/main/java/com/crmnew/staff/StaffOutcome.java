package com.crmnew.staff;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_staff_outcome",
    uniqueConstraints=@UniqueConstraint(name="uq_staff_outcome_target",columnNames={"target_kind","target_id"}),
    indexes=@Index(name="ix_staff_outcome_employee_date",columnList="employee_id,recorded_at,id"))
class StaffOutcome {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Enumerated(EnumType.STRING)
    @Column(nullable=false,updatable=false,length=12) StaffAssignment.Kind targetKind;
    @Column(nullable=false,updatable=false) Long targetId;
    @Column(nullable=false,updatable=false,length=24) String outcome;
    @Column(updatable=false) Long employeeId;
    @Column(updatable=false) Long assignmentId;
    @Column(updatable=false) Long assignmentVersion;
    @Column(updatable=false) Instant assignedAt;
    @Column(nullable=false,updatable=false) Instant recordedAt;
}
