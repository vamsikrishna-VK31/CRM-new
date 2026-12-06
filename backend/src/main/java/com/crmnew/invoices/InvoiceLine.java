package com.crmnew.invoices;

import com.crmnew.sales.Sale;
import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name="crm_invoice_line")
class InvoiceLine {
    @Id Long saleId;
    @Column(nullable=false,updatable=false) Long invoiceId;
    @Column(nullable=false,updatable=false,length=80) String saleReference;
    @Column(nullable=false,updatable=false) Long productId;
    @Column(nullable=false,updatable=false) long quantity;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal subtotal;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal tax;
    @Column(nullable=false,updatable=false,precision=19,scale=2) BigDecimal total;

    @Column(length=180,updatable=false) String itemName;
    @Column(length=80,updatable=false) String itemSku;
    @Column(precision=19,scale=2,updatable=false) BigDecimal billedUnitPrice;
    @Column(precision=19,scale=2,updatable=false) BigDecimal billedDiscount;

    protected InvoiceLine() {}
    InvoiceLine(Long invoiceId, Sale sale) {
        this.invoiceId=invoiceId; saleId=sale.id; saleReference=sale.reference;
        productId=sale.productId; quantity=sale.quantity;
        subtotal=sale.subtotal; tax=sale.tax; total=sale.total;
    }
    static InvoiceLine legacy(Invoice invoice,Sale sale){
        var result=new InvoiceLine(invoice.id,sale);
        result.saleReference=invoice.saleReference; result.subtotal=invoice.subtotal;
        result.tax=invoice.tax; result.total=invoice.total;
        return result;
    }
}
