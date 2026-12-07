package com.crmnew.notifications;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_custom_workflow")
class CustomWorkflow {
    enum Condition { ANY, LINKED_TASK, LEAD_STAGE, MIN_RATING, MIN_ORDER_TOTAL }
    enum Action { NOTIFY, FLAG }

    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,unique=true,updatable=false) int slot;
    @Column(nullable=false,length=100) String name;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=24) WorkflowAlert.Type triggerType;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=24) Condition conditionType;
    @Column(length=24) String conditionValue;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16) Action actionType;
    @Column(nullable=false) int advanceDays;
    @Column(nullable=false) boolean enabled;
    @Column(nullable=false) long revision;
    @Column(nullable=false,length=120) String changedBy;
    @Column(nullable=false) Instant changedAt;
}
