package com.crmnew.tracking;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_return_custody_disposal")
class ReturnCustodyDisposal {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,unique=true,updatable=false) Long custodyId;
    @Column(nullable=false,unique=true,updatable=false,length=80) String reference;
    @Column(nullable=false,updatable=false,length=500) String reason;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(nullable=false,updatable=false,length=120) String recordedBy;
}
