package com.crmnew.tasks;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name="crm_task",indexes=@Index(name="ix_task_state_due",columnList="state,due_date,id"))
class CrmTask {
    enum State { OPEN, COMPLETED }

    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Version Long version;
    @Column(nullable=false,length=180) String title;
    @Column(length=2000) String notes;
    // Optional CRM reference and a name snapshot keep the recorded task legible after contact changes.
    Long contactId;
    @Column(length=180) String contactName;
    @Column(name="due_date",nullable=false) LocalDate dueDate;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=12) State state;
    @Column(nullable=false) Instant createdAt;
    @Column(nullable=false,length=120) String createdBy;
    Instant completedAt;
}
