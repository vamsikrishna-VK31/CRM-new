package com.crmnew.staff;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_staff_assignment")
class StaffAssignment {
    enum Kind { LEAD, ORDER }
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Version @Column(nullable=false) Long version;
    @ManyToOne(fetch=FetchType.LAZY, optional=false)
    @JoinColumn(name="employee_id", nullable=false) Employee employee;
    @OneToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="lead_id", unique=true, updatable=false) com.crmnew.contacts.Contact lead;
    @OneToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="order_id", unique=true, updatable=false) com.crmnew.orders.SalesOrder order;
    @Column(name="lead_id", insertable=false, updatable=false) Long leadId;
    @Column(name="order_id", insertable=false, updatable=false) Long orderId;
    @Column(nullable=false) boolean active;
    @Column(nullable=false) Instant assignedAt;
    @Column(nullable=false,length=120) String assignedBy;
    Instant releasedAt;
    @Column(length=120) String releasedBy;
}
