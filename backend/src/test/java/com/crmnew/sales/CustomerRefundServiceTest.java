package com.crmnew.sales;

import com.crmnew.invoices.InvoiceService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

@DataJpaTest(properties={"spring.jpa.hibernate.ddl-auto=create-drop","spring.flyway.enabled=false"})
@Import({CustomerRefundService.class,InvoiceService.class})
class CustomerRefundServiceTest {
    @Autowired CustomerRefundService refunds;
    @Autowired PaymentRepository payments;
    @Autowired SaleRepository sales;
    @Autowired InvoiceService invoices;

    @Test
    void recordsOnlyConfirmedFundsReductionAndReopensInvoiceWithoutEditingReceipt(){
        var sale=sale("100.00");
        var payment=payment(sale,"80.00");
        payment(sale,"20.00");
        var invoice=invoices.issue(new InvoiceService.IssueRequest(sale.id,null),"finance");
        assertThat(invoice.status()).isEqualTo(InvoiceService.Status.PAID);

        var input=new CustomerRefundService.Record("RETURN-PAID-1",new BigDecimal("30.00"),today(),"Bank confirmed");
        var recorded=refunds.record(payment.id,input,"finance");
        assertThat(refunds.record(payment.id,input,"finance")).isEqualTo(recorded);
        assertThat(refunds.history(payment.id,0,25).content()).containsExactly(recorded);
        assertThat(refunds.history(payment.id,0,25).refundableAmount()).isEqualByComparingTo("50.00");
        assertThat(payments.findById(payment.id).orElseThrow().amount).isEqualByComparingTo("80.00");
        assertThat(sales.findById(sale.id).orElseThrow().credited).isZero();
        assertThat(invoices.get(invoice.id()).outstanding()).isEqualByComparingTo("30.00");
        assertThat(invoices.get(invoice.id()).status()).isEqualTo(InvoiceService.Status.PART_PAID);

        assertThatThrownBy(()->refunds.record(payment.id,new CustomerRefundService.Record("RETURN-PAID-2",
                new BigDecimal("51.00"),today(),"Exceeds original"),"finance"))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(()->refunds.record(payment.id,new CustomerRefundService.Record("RETURN-PAID-1",
                new BigDecimal("31.00"),today(),"Bank confirmed"),"finance"))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(()->refunds.record(payment.id,new CustomerRefundService.Record("RETURN-PAID-3",
                new BigDecimal("1.00"),today().plusDays(1),"Future date"),"finance"))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    private LocalDate today(){return LocalDate.now(ZoneId.of("Asia/Kolkata"));}
    private Payment payment(Sale sale,String amount){
        var p=new Payment();p.reference=UUID.randomUUID().toString();p.saleId=sale.id;p.amount=new BigDecimal(amount);
        p.method=Payment.Method.BANK_TRANSFER;p.recordedAt=Instant.now();p.recordedBy="finance";
        return payments.saveAndFlush(p);
    }
    private Sale sale(String paid){
        var s=new Sale();s.reference=UUID.randomUUID().toString();s.customerId=1L;s.productId=1L;s.warehouse="MAIN";
        s.quantity=1;s.unitPrice=new BigDecimal("100.00");s.unitCost=new BigDecimal("50.00");s.tax=BigDecimal.ZERO;
        s.subtotal=new BigDecimal("100.00");s.total=s.subtotal;s.paid=new BigDecimal(paid);s.postedAt=Instant.now();s.postedBy="sales";
        return sales.saveAndFlush(s);
    }
}
