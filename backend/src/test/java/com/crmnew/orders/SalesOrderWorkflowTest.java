package com.crmnew.orders;

import com.crmnew.catalog.*;
import com.crmnew.contacts.*;
import com.crmnew.sales.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static com.crmnew.orders.SalesOrder.State;
import static com.crmnew.orders.SalesOrderService.Action;

@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false"})
@Import({SalesOrderService.class, SaleService.class, CatalogService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SalesOrderWorkflowTest {
    @Autowired SalesOrderService service;
    @Autowired CatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired ContactRepository contacts;
    @Autowired SaleRepository sales;
    @Autowired StockMovementRepository moves;

    @Test
    void locksTransitionsAndRollsBackEveryPostedLineWhenLaterStockIsMissing() {
        var f = fixture();
        stock(f.first, f.warehouse, 8);
        stock(f.second, f.warehouse, 1);
        var quote = quote(f);
        long id = quote.order().id();
        assertThat(quote.order().state()).isEqualTo(State.QUOTATION);
        assertThat(quote.order().total()).isEqualByComparingTo("650.00");
        assertThat(sales.count()).isEqualTo(f.initialSales);
        assertThatThrownBy(() -> service.transition(id, Action.DELIVER, "test")).isInstanceOfSatisfying(
                ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        ordered(id);

        // The first line has enough stock, so the second line's failure must roll back an already attempted posting.
        assertThatThrownBy(() -> service.transition(id, Action.DELIVER, "test")).isInstanceOfSatisfying(
                ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(sales.count()).isEqualTo(f.initialSales);
        assertThat(moves.balance(f.first.id, f.warehouse)).isEqualTo(8);
        assertThat(moves.balance(f.second.id, f.warehouse)).isEqualTo(1);
        assertThat(service.get(id).order().state()).isEqualTo(State.ORDERED);
        assertThat(service.get(id).lines()).allSatisfy(x -> assertThat(x.postedSaleId()).isNull());

        stock(f.second, f.warehouse, 6);
        var delivery = service.transition(id, Action.DELIVER, "test");
        assertThat(delivery.order().state()).isEqualTo(State.DELIVERED);
        assertThat(delivery.lines()).hasSize(2).allSatisfy(x -> assertThat(x.postedSaleId()).isNotNull());
        assertThat(sales.count()).isEqualTo(f.initialSales + 2);
        assertThat(moves.balance(f.first.id, f.warehouse)).isEqualTo(6);
        assertThat(moves.balance(f.second.id, f.warehouse)).isEqualTo(4);
        assertThatThrownBy(() -> service.transition(id, Action.DELIVER, "test")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.transition(id, Action.CANCEL, "test")).isInstanceOf(ResponseStatusException.class);
        assertThat(sales.count()).isEqualTo(f.initialSales + 2);
    }

    @Test
    void rejectsPriceChangesUntilOrderIsCancelledAndRequoted() {
        var f = fixture();
        stock(f.first, f.warehouse, 6);
        stock(f.second, f.warehouse, 6);
        long id = quote(f).order().id();
        ordered(id);
        var changed = products.findById(f.second.id).orElseThrow();
        changed.unitPrice = new BigDecimal("145.00");
        products.saveAndFlush(changed);
        assertThatThrownBy(() -> service.transition(id, Action.DELIVER, "test")).isInstanceOfSatisfying(
                ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getReason()).contains("changed");
                });
        assertThat(sales.count()).isEqualTo(f.initialSales);
        assertThat(moves.balance(f.first.id, f.warehouse)).isEqualTo(6);
        assertThat(service.transition(id, Action.CANCEL, "test").order().state()).isEqualTo(State.CANCELLED);
        assertThat(service.get(id).lines().getLast().unitPrice()).isEqualByComparingTo("150.00");
        assertThat(quote(f).lines().getLast().unitPrice()).isEqualByComparingTo("145.00");
    }

    @Test
    void rejectsRepeatedProductsAndDoesNotCreateAnyOrder() {
        var f = fixture();
        long before = service.list(0, 25).totalElements();
        var item = new SalesOrderService.Items(f.first.id, 1);
        assertThatThrownBy(() -> service.quote(new SalesOrderService.QuoteRequest(f.customer.id, f.warehouse, List.of(item, item)), "test"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThat(service.list(0, 25).totalElements()).isEqualTo(before);
    }

    private void ordered(long id) {
        assertThat(service.transition(id, Action.APPROVE, "test").order().state()).isEqualTo(State.APPROVED);
        assertThat(service.transition(id, Action.ORDER, "test").order().state()).isEqualTo(State.ORDERED);
    }

    private SalesOrderService.OrderDetail quote(Fixture f) {
        return service.quote(new SalesOrderService.QuoteRequest(f.customer.id, f.warehouse,
                List.of(new SalesOrderService.Items(f.first.id, 2), new SalesOrderService.Items(f.second.id, 3))), "test");
    }

    private void stock(Product p, String warehouse, long quantity) {
        catalog.move(new CatalogService.StockInput(p.id, warehouse, quantity, CatalogService.Direction.IN, "TEST"), "test");
    }

    private Fixture fixture() {
        var customer = new Contact();
        customer.kind = Contact.Kind.CUSTOMER;
        customer.name = "Test Client";
        contacts.saveAndFlush(customer);
        return new Fixture(customer, product("100.00"), product("150.00"),
                UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT), sales.count());
    }

    private Product product(String price) {
        var p = new Product();
        p.sku = UUID.randomUUID().toString();
        p.name = p.sku;
        p.unitPrice = new BigDecimal(price);
        p.unitCost = new BigDecimal("10.00");
        p.taxRate = new BigDecimal("0.00");
        return products.saveAndFlush(p);
    }

    private record Fixture(Contact customer, Product first, Product second, String warehouse, long initialSales) {}
}
