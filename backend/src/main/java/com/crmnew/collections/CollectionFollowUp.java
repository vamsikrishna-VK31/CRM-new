package com.crmnew.collections;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "crm_collection_followup")
class CollectionFollowUp {
    enum Status { OPEN, CONTACTED, PROMISE_TO_PAY, DISPUTED }
    @Id @Column(name = "invoice_id") Long invoiceId;
    @Version Long version;
    @Column(length = 80) String assignee;
    LocalDate nextActionDate;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) Status status;
    @Column(length = 2000) String note;
    @Column(nullable = false) Instant updatedAt;
    @Column(nullable = false, length = 120) String updatedBy;
}
