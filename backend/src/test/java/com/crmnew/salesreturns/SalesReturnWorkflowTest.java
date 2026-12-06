package com.crmnew.salesreturns;

import com.crmnew.catalog.*;
import com.crmnew.contacts.*;
import com.crmnew.invoices.*;
import com.crmnew.sales.*;
import com.crmnew.tracking.StockTrackingService;
import org.junit.jupiter.api.Test;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(properties={"spring.jpa.hibernate.ddl-auto=create-drop","spring.flyway.enabled=false"})
@Import({SalesReturnService.class,SaleService.class,InvoiceService.class,CatalogService.class,StockTrackingService.class})
@Transactional(propagation=Propagation.NOT_SUPPORTED)
class SalesReturnWorkflowTest {
    @Autowired SalesReturnService returns;
    @Autowired SalesReturnRepository returnRepository;
    @Autowired SaleService salesFlow;
    @Autowired SaleRepository sales;
    @Autowired PaymentRepository payments;
    @Autowired InvoiceService invoices;
    @Autowired InvoiceRepository invoiceRows;
    @Autowired ContactRepository contacts;
    @Autowired CatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired StockMovementRepository movements;

    @Test
    void roundsCumulativelyAndReplaysWithoutRestockingTwice() {
        Sale sale=sample("0.10","0.06","3.33",3);
        String firstRef=ref();
        var first=post(sale,1,firstRef);
        assertThat(first.tax()).isEqualByComparingTo("0.00");
        assertThat(first.total()).isEqualByComparingTo("0.10");
        assertThat(post(sale,1,firstRef.toLowerCase(java.util.Locale.ROOT))).isEqualTo(first);
        assertThat(movements.balance(sale.productId,sale.warehouse)).isEqualTo(1);
        conflict(()->post(sale,2,firstRef));
        var second=post(sale,1,ref());
        var third=post(sale,1,ref());
        assertThat(second.tax()).isEqualByComparingTo("0.01");
        assertThat(third.tax()).isEqualByComparingTo("0.00");
        assertThat(returnRepository.totalsBySale(sale.id).getTotal()).isEqualByComparingTo(sale.total);
        assertThat(returnRepository.totalsBySale(sale.id).getProductCost()).isEqualByComparingTo("0.18");
        assertThat(movements.balance(sale.productId,sale.warehouse)).isEqualTo(3);
        assertThat(sales.findById(sale.id).orElseThrow().credited).isEqualByComparingTo("0.31");
        conflict(()->post(sale,1,ref()));
    }

    @Test
    void capsAgainstCollectedAmountAndSettlesInvoiceWithoutCreatingRefundPayment() {
        Sale sale=sample("100.00","60.00","18.00",3);
        long invoiceCount=invoiceRows.countOutstanding();
        var invoice=invoices.issue(new InvoiceService.IssueRequest(sale.id,null),"accountant");
        pay(sale,"118.00");
        long paidRecords=payments.count();
        conflict(()->post(sale,3,ref()));
        assertThat(returnRepository.totalsBySale(sale.id).getQuantity()).isZero();
        assertThat(movements.balance(sale.productId,sale.warehouse)).isZero();

        var credit=post(sale,2,ref());
        assertThat(credit.total()).isEqualByComparingTo("236.00");
        assertThat(credit.subtotal()).isEqualByComparingTo("200.00");
        assertThat(credit.tax()).isEqualByComparingTo("36.00");
        var adjusted=invoices.get(invoice.id());
        assertThat(adjusted.status()).isEqualTo(InvoiceService.Status.CREDITED);
        assertThat(adjusted.outstanding()).isEqualByComparingTo("0.00");
        assertThat(adjusted.paid()).isEqualByComparingTo("118.00");
        assertThat(adjusted.credited()).isEqualByComparingTo("236.00");
        assertThat(invoiceRows.countOutstanding()).isEqualTo(invoiceCount);
        assertThat(payments.count()).isEqualTo(paidRecords);
        conflict(()->pay(sale,"0.01"));
        assertThat(movements.balance(sale.productId,sale.warehouse)).isEqualTo(2);
    }

    @Test
    void unsuccessfulWarehouseReceiptRollsBackCreditAndPreservesPostedSale() {
        Sale sale=sample("100.00","40.00","0.00",1);
        Product p=products.findById(sale.productId).orElseThrow();
        p.active=false;
        products.saveAndFlush(p);
        String reference=ref();
        conflict(()->post(sale,1,reference));
        assertThat(returnRepository.findByReference(reference)).isEmpty();
        assertThat(sales.findById(sale.id).orElseThrow().credited).isEqualByComparingTo("0.00");
        assertThat(movements.balance(sale.productId,sale.warehouse)).isZero();
    }

    private Sale sample(String unitPrice,String unitCost,String taxRate,long quantity) {
        var c=new Contact();
        c.kind=Contact.Kind.CUSTOMER;c.name="Test customer";contacts.saveAndFlush(c);
        var p=new Product();p.sku=ref();p.name="Test item";
        p.unitPrice=new BigDecimal(unitPrice);p.unitCost=new BigDecimal(unitCost);p.taxRate=new BigDecimal(taxRate);
        products.saveAndFlush(p);
        String warehouse=ref();
        catalog.move(new CatalogService.StockInput(p.id,warehouse,quantity,CatalogService.Direction.IN,"TEST OPEN"),"test");
        return salesFlow.post(new SaleService.SaleInput(ref(),c.id,p.id,warehouse,quantity),"test");
    }
    private SalesReturnService.ReturnView post(Sale sale,long quantity,String reference){
        return returns.post(new SalesReturnService.PostReturn(sale.id,quantity,reference,"Accepted goods"),"accountant");
    }
    private void pay(Sale sale,String amount){
        salesFlow.pay(sale.id,new SaleService.PaymentInput(ref(),new BigDecimal(amount),Payment.Method.CASH),"accountant");
    }
    private void conflict(ThrowingCallable action){
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode().value()).isEqualTo(409));
    }
    private String ref(){return UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT);}
}
