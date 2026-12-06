package com.crmnew.staff;

import jakarta.persistence.*;
import java.time.*;

@Entity
@Table(name="crm_attendance",
    uniqueConstraints=@UniqueConstraint(name="uq_attendance_employee_date",columnNames={"employee_id","attendance_date"}),
    indexes=@Index(name="ix_attendance_date",columnList="attendance_date,id"))
class Attendance {
    enum Status { PRESENT, HALF_DAY, ABSENT, LEAVE }

    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Version Long version;
    @Column(name="employee_id",nullable=false) Long employeeId;
    @Column(name="attendance_date",nullable=false) LocalDate attendanceDate;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16) Status status;
    @Column(nullable=false,length=120) String recordedBy;
    @Column(nullable=false) Instant recordedAt;
}
