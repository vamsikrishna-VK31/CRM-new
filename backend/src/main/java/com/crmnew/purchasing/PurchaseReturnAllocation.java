package com.crmnew.purchasing;

import jakarta.persistence.*;

@Entity
@Table(name="crm_purchase_return_allocation",uniqueConstraints=@UniqueConstraint(columnNames={"return_line_id","receipt_allocation_id"}))
class PurchaseReturnAllocation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="return_line_id",nullable=false,updatable=false) PurchaseReturnLine line;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="receipt_allocation_id",nullable=false,updatable=false) PurchaseReceiptAllocation receiptAllocation;
    @Column(nullable=false,unique=true,updatable=false) Long movementId;
    @Column(nullable=false,updatable=false) long quantity;
}
