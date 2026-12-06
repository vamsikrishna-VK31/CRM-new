package com.crmnew.dashboard;

import com.crmnew.catalog.Product;
import com.crmnew.catalog.StockMovement;
import com.crmnew.contacts.Contact;
import com.crmnew.sales.Sale;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false"})
class DashboardQueriesTest {
    @Autowired EntityManager em;

    @Test
    void groupedQueriesIncludeUnsoldProductsAndOnlyOpenBalances() {
        var p = product("P1");
        var q = product("P2");
        var customer = new Contact();
        customer.kind = Contact.Kind.CUSTOMER;
        customer.name = "Client";
        em.persist(customer);
        var lead = new Contact();
        lead.kind = Contact.Kind.LEAD;
        lead.name = "Prospect";
        lead.stage = Contact.Stage.WON;
        em.persist(lead);
        var move = new StockMovement();
        move.productId = p.id;
        move.warehouse = "MAIN";
        move.quantity = 5;
        move.reference = "STOCK-IN";
        move.recordedAt = Instant.parse("2026-12-06T05:00:00Z");
        move.recordedBy = "test";
        em.persist(move);
        var sale = new Sale();
        sale.reference = "S1";
        sale.customerId = customer.id;
        sale.productId = p.id;
        sale.warehouse = "MAIN";
        sale.quantity = 1;
        sale.unitPrice = new BigDecimal("100.00");
        sale.unitCost = p.unitCost;
        sale.subtotal = sale.unitPrice;
        sale.tax = new BigDecimal("18.00");
        sale.total = new BigDecimal("118.00");
        sale.paid = new BigDecimal("30.00");
        sale.postedAt = Instant.parse("2026-12-06T05:00:00Z");
        sale.postedBy = "test";
        em.persist(sale);
        em.flush();

        var queries = new DashboardQueries(em);
        assertThat(queries.productStock()).hasSize(2).anySatisfy(s -> {
            assertThat(s.productId()).isEqualTo(p.id);
            assertThat(s.quantity()).isEqualTo(5);
        }).anySatisfy(s -> {
            assertThat(s.productId()).isEqualTo(q.id);
            assertThat(s.quantity()).isZero();
        });
        assertThat(queries.leadFunnel()).containsExactly(new DashboardQueries.StageTotal(Contact.Stage.WON, 1));
        assertThat(queries.debtors()).singleElement().satisfies(b -> {
            assertThat(b.customerId()).isEqualTo(customer.id);
            assertThat(b.amount()).isEqualByComparingTo("88.00");
        });
    }

    @Test
    void customerCoverageCountsOnlyRetainedDatedCustomersAcrossBusinessMidnight(){
        var justBefore=contact(Contact.Kind.CUSTOMER,"2026-12-05T18:29:59Z");
        contact(Contact.Kind.CUSTOMER,"2026-12-05T18:30:00Z");
        contact(Contact.Kind.CUSTOMER,"2026-12-06T03:00:00Z");
        contact(Contact.Kind.CUSTOMER,"2026-12-06T06:30:00Z");  // cutoff: excluded
        contact(Contact.Kind.LEAD,"2026-12-04T12:00:00Z");     // leads: excluded
        var legacy=contact(Contact.Kind.CUSTOMER,"2020-05-10T12:00:00Z");
        em.flush();
        em.createNativeQuery("update crm_contact set created_at=null where id=:id").setParameter("id",legacy.id).executeUpdate();

        var q=new DashboardQueries(em);
        var end=Instant.parse("2026-12-06T06:30:00Z");
        var coverage=q.customerDateCoverage(end);
        assertThat(coverage.firstKnown()).isEqualTo(justBefore.createdAt);
        assertThat(coverage.undated()).isEqualTo(1);
        assertThat(q.knownNewCustomers(Instant.parse("2026-12-05T18:30:00Z"),end))
                .containsExactly(new DashboardQueries.CustomerDateCount(java.time.LocalDate.of(2026,12,6),2));
    }

    private Contact contact(Contact.Kind kind,String time){
        var c=new Contact();
        c.kind=kind;c.name=kind.name();c.createdAt=Instant.parse(time);
        em.persist(c);
        return c;
    }

    private Product product(String sku) {
        var p = new Product();
        p.sku = sku;
        p.name = sku;
        p.unitPrice = new BigDecimal("100.00");
        p.unitCost = new BigDecimal("60.00");
        p.taxRate = new BigDecimal("18.00");
        em.persist(p);
        return p;
    }
}
