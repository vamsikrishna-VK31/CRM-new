package com.crmnew.analytics;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name="crm_inventory_valuation_observation")
class InventoryValuationObservation {
    @Id LocalDate asOfDate;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal valueAmount;
    @Column(nullable=false,updatable=false,length=80) String sourceReference;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(nullable=false,updatable=false,length=120) String recordedBy;
}
