package com.crmnew.orders;

import jakarta.persistence.*;

@Entity
@Table(name="crm_order_stock_allocation",uniqueConstraints={
        @UniqueConstraint(name="uq_crm_sale_allocation_identity",columnNames={"sale_id","identity_id"}),
        @UniqueConstraint(name="uq_crm_order_allocation_ledger",columnNames="ledger_id")
})
public class SalesOrderStockAllocation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(name="order_line_id",nullable=false,updatable=false) Long orderLineId;
    @Column(name="sale_id",nullable=false,updatable=false) Long saleId;
    @Column(name="identity_id",nullable=false,updatable=false) Long identityId;
    @Column(name="ledger_id",nullable=false,updatable=false) Long ledgerId;
    @Column(nullable=false,length=80,updatable=false) String code;
    @Column(nullable=false,updatable=false) long quantity;
    protected SalesOrderStockAllocation(){}
}
