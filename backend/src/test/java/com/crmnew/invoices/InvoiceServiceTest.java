package com.crmnew.invoices;

import com.crmnew.sales.Sale;
import com.crmnew.sales.SaleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false"})
@Import(InvoiceService.class)
class InvoiceServiceTest {
    @Autowired InvoiceService service;
    @Autowired InvoiceRepository invoices;
    @Autowired SaleRepository sales;

    @Test
    void issuedInvoiceUsesExistingLedgerAndCannotBeRepeated() {
        var sale = sale("25.00");
        var initial = service.issue(new InvoiceService.IssueRequest(sale.id, null), "accountant");
        assertThat(initial.number()).startsWith("INV-");
        assertThat(initial.saleId()).isEqualTo(sale.id);
        assertThat(initial.total()).isEqualByComparingTo("118.00");
        assertThat(initial.paid()).isEqualByComparingTo("25.00");
        assertThat(initial.outstanding()).isEqualByComparingTo("93.00");
        assertThat(initial.status()).isEqualTo(InvoiceService.Status.PART_PAID);
        assertThat(initial.dueDate()).isEqualTo(initial.issuedDate().plusDays(30));
        assertThat(invoices.countOutstanding()).isEqualTo(1);
        assertThat(service.list(0, 25).content()).containsExactly(initial);

        sale.paid = new BigDecimal("118.00");
        sales.saveAndFlush(sale);
        var paid = service.get(initial.id());
        assertThat(paid.status()).isEqualTo(InvoiceService.Status.PAID);
        assertThat(paid.outstanding()).isEqualByComparingTo("0.00");
        assertThat(invoices.countOutstanding()).isZero();
        assertThatThrownBy(() -> service.issue(new InvoiceService.IssueRequest(sale.id, initial.dueDate().plusDays(1)), "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }

    @Test
    void validatesDueDateBeforeWritingAnInvoice() {
        var sale = sale("0.00");
        var yesterday = LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1);
        assertThatThrownBy(() -> service.issue(new InvoiceService.IssueRequest(sale.id, yesterday), "accountant"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void databaseUniqueConstraintPreventsDuplicateInvoice() {
        var sale = sale("0.00");
        service.issue(new InvoiceService.IssueRequest(sale.id, null), "admin");
        var now = Instant.now();
        var today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        assertThatThrownBy(() -> invoices.saveAndFlush(new Invoice(sale, today, today.plusDays(10), now, "another-user")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Sale sale(String paid) {
        var sale = new Sale();
        sale.reference = "S-" + UUID.randomUUID();
        sale.customerId = 1L;
        sale.productId = 2L;
        sale.warehouse = "MAIN";
        sale.quantity = 1;
        sale.unitPrice = new BigDecimal("100.00");
        sale.unitCost = new BigDecimal("60.00");
        sale.subtotal = sale.unitPrice;
        sale.tax = new BigDecimal("18.00");
        sale.total = new BigDecimal("118.00");
        sale.paid = new BigDecimal(paid);
        sale.postedAt = Instant.now();
        sale.postedBy = "sales";
        return sales.saveAndFlush(sale);
    }
}
