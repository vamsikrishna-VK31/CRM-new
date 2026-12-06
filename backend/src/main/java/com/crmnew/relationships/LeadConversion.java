package com.crmnew.relationships;

import com.crmnew.contacts.Contact;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_lead_conversion",
       uniqueConstraints = {
           @UniqueConstraint(name = "uq_lead_conversion_lead", columnNames = "lead_id"),
           @UniqueConstraint(name = "uq_lead_conversion_customer", columnNames = "customer_id")
       })
class LeadConversion {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "lead_id", nullable = false, updatable = false)
    Contact lead;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false, updatable = false)
    Contact customer;
    @Column(name = "lead_id", insertable = false, updatable = false) Long leadId;
    @Column(name = "customer_id", insertable = false, updatable = false) Long customerId;
    @Column(nullable = false, updatable = false) Instant convertedAt;
    @Column(nullable = false, updatable = false, length = 120) String convertedBy;

    protected LeadConversion() {}

    LeadConversion(Contact lead, Contact customer, Instant convertedAt, String convertedBy) {
        this.lead = lead;
        this.customer = customer;
        this.leadId = lead.id;
        this.customerId = customer.id;
        this.convertedAt = convertedAt;
        this.convertedBy = convertedBy;
    }
}
