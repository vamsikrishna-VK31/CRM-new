package com.crmnew.tracking;

import jakarta.persistence.*;

@Entity
@Table(name="crm_direct_sale_allocation",uniqueConstraints=@UniqueConstraint(columnNames={"sale_id","identity_id"}))
class DirectSaleAllocation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long saleId;
    @Column(nullable=false,updatable=false) Long identityId;
    @Column(nullable=false,unique=true,updatable=false) Long ledgerId;
    @Column(nullable=false,updatable=false,length=80) String code;
    @Column(nullable=false,updatable=false) long quantity;
}
