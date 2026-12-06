package com.crmnew.salesreturns;

import jakarta.persistence.*;

@Entity
@Table(name="crm_sales_return_allocation",
       uniqueConstraints=@UniqueConstraint(columnNames={"sales_return_id","source_allocation_id"}))
class SalesReturnAllocation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(nullable=false,updatable=false) Long salesReturnId;
    @Column(nullable=false,updatable=false) Long sourceAllocationId;
    @Column(nullable=false,unique=true,updatable=false) Long movementId;
    @Column(nullable=false,updatable=false) long quantity;
}
