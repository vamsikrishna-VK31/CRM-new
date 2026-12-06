package com.crmnew.tracking;

import jakarta.persistence.*;

@Entity
@Table(name="crm_return_custody")
class ReturnCustody {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long salesReturnId;
    @Column(updatable=false) Long identityId;
    @Column(nullable=false,updatable=false) Long productId;
    @Column(nullable=false,updatable=false,length=80) String warehouse;
    @Column(nullable=false,updatable=false) long quantity;
    @Enumerated(EnumType.STRING)
    @Column(nullable=false,updatable=false,length=20) StockTrackingService.Custody disposition;
}
