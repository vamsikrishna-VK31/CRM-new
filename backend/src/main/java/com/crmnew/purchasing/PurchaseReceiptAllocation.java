package com.crmnew.purchasing;

import jakarta.persistence.*;

/** Links each separately traced inbound movement to the exact receipt line that posted it. */
@Entity
@Table(name="crm_purchase_receipt_allocation",uniqueConstraints=@UniqueConstraint(
        name="uq_receipt_identity_pair",columnNames={"receipt_line_id","identity_id"}))
class PurchaseReceiptAllocation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="receipt_line_id",nullable=false,updatable=false)
    PurchaseReceiptLine line;
    @Column(nullable=false,updatable=false) Long identityId;
    @Column(nullable=false,updatable=false) long quantity;
    @Column(nullable=false,unique=true,updatable=false) Long movementId;
}
