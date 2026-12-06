package com.crmnew.orders;

import com.crmnew.catalog.*;
import com.crmnew.contacts.*;
import com.crmnew.sales.*;
import com.crmnew.security.AccountRole;
import com.crmnew.tracking.StockTrackingService;
import com.crmnew.invoices.*;
import com.crmnew.salesreturns.SalesReturnService;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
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
@Import({SalesOrderService.class, SaleService.class, CatalogService.class, InvoiceService.class, SalesReturnService.class, StockTrackingService.class})
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SalesOrderWorkflowTest {
    @Autowired SalesOrderService service;
    @Autowired CatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired ContactRepository contacts;
    @Autowired SaleRepository sales;
    @Autowired StockMovementRepository moves;
    @Autowired InvoiceService invoiceService;
    @Autowired SalesReturnService returns;
    @Autowired QuoteRevisionRepository revisions;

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

    @Test
    void revisionsPreserveOldQuoteAndBlockStaleEditsOrApproval() {
        var f=fixture();
        var original=quote(f);
        long id=original.order().id();
        var update=new SalesOrderService.ReviseRequest(original.order().version(),f.customer.id,f.warehouse,
                List.of(new SalesOrderService.Items(f.second.id,2,new BigDecimal("25.00"))));
        var revised=service.revise(id,update,"editor");
        assertThat(revised.order().revisionNumber()).isEqualTo(2);
        assertThat(revised.order().version()).isGreaterThan(original.order().version());
        assertThat(revised.lines()).hasSize(1);
        assertThat(revised.order().total()).isEqualByComparingTo("275.00");
        assertThat(revised.lines().getFirst().discount()).isEqualByComparingTo("25.00");
        assertThatThrownBy(()->service.revise(id,update,"stale editor")).isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(()->service.approve(id,new SalesOrderService.ApprovalRequest(original.order().version()),"reviewer",AccountRole.MANAGER))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        var history=service.revisionHistory(id,0,10);
        assertThat(history.content()).extracting(SalesOrderService.RevisionView::revisionNumber).containsExactly(2,1);
        assertThat(history.content().getLast().snapshot().order().total()).isEqualByComparingTo("650.00");
        assertThat(history.content().getLast().snapshot().lines()).hasSize(2);
        assertThat(history.content().getFirst().recordedBy()).isEqualTo("editor");
        var approved=service.approve(id,new SalesOrderService.ApprovalRequest(revised.order().version()),"reviewer",AccountRole.MANAGER);
        assertThat(approved.order().state()).isEqualTo(State.APPROVED);
        var afterApproval=new SalesOrderService.ReviseRequest(approved.order().version(),f.customer.id,f.warehouse,
                List.of(new SalesOrderService.Items(f.second.id,1)));
        assertThatThrownBy(()->service.revise(id,afterApproval,"editor")).isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(service.revisionHistory(id,0,10).content()).hasSize(2);
    }

    @Test
    void lineDiscountFlowsToPostedTaxInvoiceAndExactReturnCredit() {
        var f=fixture();
        var p=products.findById(f.first.id).orElseThrow();
        p.taxRate=new BigDecimal("18.00");products.saveAndFlush(p);
        stock(p,f.warehouse,3);
        var quote=service.quote(new SalesOrderService.QuoteRequest(f.customer.id,f.warehouse,
                List.of(new SalesOrderService.Items(p.id,3,new BigDecimal("10.00")))),"editor");
        long id=quote.order().id();
        assertThat(quote.order().subtotal()).isEqualByComparingTo("290.00");
        assertThat(quote.order().tax()).isEqualByComparingTo("52.20");
        ordered(id);
        var delivery=service.transition(id,Action.DELIVER,"editor");
        long postedId=delivery.lines().getFirst().postedSaleId();
        var posted=sales.findById(postedId).orElseThrow();
        assertThat(posted.unitPrice).isEqualByComparingTo("100.00");
        assertThat(posted.discount).isEqualByComparingTo("10.00");
        assertThat(posted.subtotal).isEqualByComparingTo("290.00");
        var invoice=invoiceService.issue(new InvoiceService.IssueRequest(postedId,null),"accountant");
        assertThat(invoice.total()).isEqualByComparingTo("342.20");
        var firstReturn=returns.post(new SalesReturnService.PostReturn(postedId,1,UUID.randomUUID().toString(),"Goods received"),"accountant");
        assertThat(firstReturn.subtotal()).isEqualByComparingTo("96.67");
        assertThat(firstReturn.tax()).isEqualByComparingTo("17.40");
        var lastReturn=returns.post(new SalesReturnService.PostReturn(postedId,2,UUID.randomUUID().toString(),"Goods received"),"accountant");
        assertThat(firstReturn.total().add(lastReturn.total())).isEqualByComparingTo(posted.total);
        assertThat(invoiceService.get(invoice.id()).outstanding()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(moves.balance(p.id,f.warehouse)).isEqualTo(3);
    }

    @Test
    void rejectsDiscountAboveGrossOrUnsupportedPrecisionWithoutLosingExistingRevision() {
        var f=fixture();
        var original=quote(f);
        for(String unsupported:List.of("100.01","0.001")){
            var bad=new SalesOrderService.ReviseRequest(original.order().version(),f.customer.id,f.warehouse,
                    List.of(new SalesOrderService.Items(f.first.id,1,new BigDecimal(unsupported))));
            assertThatThrownBy(()->service.revise(original.order().id(),bad,"test")).isInstanceOfSatisfying(ResponseStatusException.class,
                    e->assertThat(e.getStatusCode().value()).isEqualTo(400));
        }
        assertThat(service.get(original.order().id()).order().version()).isEqualTo(original.order().version());
        assertThat(service.revisionHistory(original.order().id(),0,10).content()).hasSize(1);
    }

    @Test
    void thresholdAndSeparationUsePersistedPolicyAndCaptureAnImmutableDecision(){
        var fixture=fixture();
        var current=service.approvalPolicy();
        var newPolicy=new SalesOrderService.PolicyInput(current.version(),new BigDecimal("650.00"),true);
        expects(403,()->service.updateApprovalPolicy(newPolicy,"manager",AccountRole.MANAGER));
        var saved=service.updateApprovalPolicy(newPolicy,"policy-owner",AccountRole.BUSINESS_OWNER);
        try {
            assertThat(saved.version()).isEqualTo(current.version()+1);
            assertThat(saved.escalationThreshold()).isEqualTo("650.00");
            expects(409,()->service.updateApprovalPolicy(newPolicy,"policy-owner",AccountRole.BUSINESS_OWNER));
            var quote=quote(fixture);
            long id=quote.order().id();
            var unchanged=quote.lines().stream().map(l->new SalesOrderService.Items(l.productId(),l.quantity(),l.discount())).toList();
            var first=service.revise(id,new SalesOrderService.ReviseRequest(quote.order().version(),fixture.customer.id,
                    fixture.warehouse,unchanged),"first-editor");
            var revised=service.revise(id,new SalesOrderService.ReviseRequest(first.order().version(),fixture.customer.id,
                    fixture.warehouse,unchanged),"latest-editor");
            long version=revised.order().version();
            var approval=new SalesOrderService.ApprovalRequest(version,saved.version());
            expects(403,()->service.approve(id,approval,"TEST",AccountRole.BUSINESS_OWNER));
            expects(403,()->service.approve(id,approval,"FIRST-EDITOR",AccountRole.SUPER_ADMIN));
            expects(403,()->service.approve(id,approval,"latest-editor",AccountRole.SUPER_ADMIN));
            expects(403,()->service.approve(id,approval,"other-manager",AccountRole.MANAGER));
            expects(409,()->service.approve(id,new SalesOrderService.ApprovalRequest(version,current.version()),
                    "review-owner",AccountRole.BUSINESS_OWNER));
            assertThat(service.approvalReview(id,"other-manager",AccountRole.MANAGER).reason()).contains("business owner");
            assertThat(service.approvalReview(id,"review-owner",AccountRole.BUSINESS_OWNER).permitted()).isTrue();
            assertThat(service.approvalReview(id,"review-owner",AccountRole.BUSINESS_OWNER).evidence()).isNull();
            service.approve(id,approval,"review-owner",AccountRole.BUSINESS_OWNER);
            var evidence=service.approvalReview(id,"sales",AccountRole.SALES_EXECUTIVE).evidence();
            assertThat(evidence.approvedBy()).isEqualTo("review-owner");
            assertThat(evidence.approvedTotal()).isEqualByComparingTo("650.00");
            assertThat(evidence.revisionNumber()).isEqualTo(3);
            assertThat(evidence.policyVersion()).isEqualTo(saved.version());
            assertThat(evidence.separateDuties()).isTrue();
            expects(409,()->service.approve(id,approval,"review-owner",AccountRole.BUSINESS_OWNER));

            var smaller=service.quote(new SalesOrderService.QuoteRequest(fixture.customer.id,fixture.warehouse,
                    List.of(new SalesOrderService.Items(fixture.first.id,1))),"sales");
            service.approve(smaller.order().id(),new SalesOrderService.ApprovalRequest(smaller.order().version(),saved.version()),
                    "other-manager",AccountRole.MANAGER);
        } finally {
            service.updateApprovalPolicy(new SalesOrderService.PolicyInput(saved.version(),null,false),"policy-owner",AccountRole.BUSINESS_OWNER);
        }
    }

    @Test
    void escalatedQuotesRequireTwoDistinctReviewersBoundToTheQuoteAndCurrentPolicy() {
        var f=fixture();
        var current=service.approvalPolicy();
        var owner=AccountRole.BUSINESS_OWNER;
        var manager=AccountRole.MANAGER;
        var initial=SalesOrderService.ApprovalStage.INITIAL;
        var finalStage=SalesOrderService.ApprovalStage.FINAL;
        expects(400,()->service.updateApprovalPolicy(new SalesOrderService.PolicyInput(current.version(),null,true,true),"owner",owner));
        var enabled=service.updateApprovalPolicy(new SalesOrderService.PolicyInput(current.version(),new BigDecimal("650.00"),true,true),
                "owner",owner);
        try {
            var quote=quote(f); long id=quote.order().id(); long version=quote.order().version();
            long policy=enabled.version();
            assertThat(service.approvalReview(id,"review-manager",manager).nextStage()).isEqualTo(initial);
            expects(409,()->service.approve(id,new SalesOrderService.ApprovalRequest(version,policy),"owner",owner));
            expects(409,()->service.approve(id,new SalesOrderService.ApprovalRequest(version,policy,finalStage),"owner",owner));
            expects(409,()->service.approve(id,new SalesOrderService.ApprovalRequest(version,null,initial),"review-manager",manager));
            var step1=new SalesOrderService.ApprovalRequest(version,policy,initial);
            expects(403,()->service.approve(id,step1,"test",manager));
            var pending=service.approve(id,step1,"review-manager",manager);
            assertThat(pending.order().state()).isEqualTo(State.QUOTATION);
            assertThat(pending.order().version()).isEqualTo(version);
            expects(409,()->service.transition(id,Action.ORDER,"review-manager"));
            expects(409,()->service.approve(id,step1,"other",owner));
            var stage2=service.approvalReview(id,"owner",owner);
            assertThat(stage2.nextStage()).isEqualTo(finalStage);
            assertThat(stage2.initialReview().reviewedBy()).isEqualTo("review-manager");
            assertThat(stage2.initialReview().reviewedTotal()).isEqualByComparingTo("650.00");
            expects(403,()->service.approve(id,new SalesOrderService.ApprovalRequest(version,policy,finalStage),"REVIEW-MANAGER",owner));
            expects(403,()->service.approve(id,new SalesOrderService.ApprovalRequest(version,policy,finalStage),"other-manager",manager));

            var lineItems=quote.lines().stream().map(l->new SalesOrderService.Items(l.productId(),l.quantity(),l.discount())).toList();
            var revised=service.revise(id,new SalesOrderService.ReviseRequest(version,f.customer.id,f.warehouse,lineItems),"editor");
            long revisionVersion=revised.order().version();
            assertThat(service.approvalReview(id,"owner",owner).nextStage()).isEqualTo(initial);
            assertThat(service.approvalReview(id,"owner",owner).initialReview()).isNull();
            expects(409,()->service.approve(id,new SalesOrderService.ApprovalRequest(version,policy,finalStage),"owner",owner));
            service.approve(id,new SalesOrderService.ApprovalRequest(revisionVersion,policy,initial),"staff",manager);

            var changed=service.updateApprovalPolicy(new SalesOrderService.PolicyInput(policy,new BigDecimal("600.00"),false),
                    "owner",owner);
            assertThat(changed.multiStage()).isTrue(); // Older clients cannot silently disable staged approval.
            assertThat(service.approvalReview(id,"owner",owner).nextStage()).isEqualTo(initial);
            expects(409,()->service.approve(id,new SalesOrderService.ApprovalRequest(revisionVersion,policy,finalStage),"owner",owner));
            service.approve(id,new SalesOrderService.ApprovalRequest(revisionVersion,changed.version(),initial),"staff",manager);
            var approved=service.approve(id,new SalesOrderService.ApprovalRequest(revisionVersion,changed.version(),finalStage),"owner",owner);
            assertThat(approved.order().state()).isEqualTo(State.APPROVED);
            var evidence=service.approvalReview(id,"owner",owner).evidence();
            assertThat(evidence.approvedBy()).isEqualTo("owner");
            assertThat(evidence.initialReview().reviewedBy()).isEqualTo("staff");
            assertThat(evidence.initialReview().quoteVersion()).isEqualTo(revisionVersion);
            assertThat(evidence.initialReview().policyVersion()).isEqualTo(changed.version());
            assertThat(evidence.initialReview().revisionNumber()).isEqualTo(2);
            assertThat(evidence.policyVersion()).isEqualTo(changed.version());

            var below=service.quote(new SalesOrderService.QuoteRequest(f.customer.id,f.warehouse,
                    List.of(new SalesOrderService.Items(f.first.id,1))),"creator");
            long belowId=below.order().id();
            assertThat(service.approvalReview(belowId,"staff",manager).nextStage()).isEqualTo(SalesOrderService.ApprovalStage.SINGLE);
            assertThat(service.approve(belowId,new SalesOrderService.ApprovalRequest(below.order().version()),"staff",manager)
                    .order().state()).isEqualTo(State.APPROVED);
            service.updateApprovalPolicy(new SalesOrderService.PolicyInput(changed.version(),null,false,false),"owner",owner);
            assertThat(service.approvalReview(id,"owner",owner).evidence()).isEqualTo(evidence);
        } finally {
            var latest=service.approvalPolicy();
            service.updateApprovalPolicy(new SalesOrderService.PolicyInput(latest.version(),null,false,false),"owner",owner);
        }
    }

    @Test
    void closesOnlyUnshippedUnitsAndPreservesPostedShipmentAndInvoice(){
        var f=fixture();
        var p=products.findById(f.first.id).orElseThrow();
        p.taxRate=new BigDecimal("18.00"); products.saveAndFlush(p);
        stock(p,f.warehouse,5);
        var quote=service.quote(new SalesOrderService.QuoteRequest(f.customer.id,f.warehouse,List.of(
                new SalesOrderService.Items(p.id,3,new BigDecimal("10.00")),
                new SalesOrderService.Items(f.second.id,1))),"editor");
        long id=quote.order().id(); long line=quote.lines().getFirst().id();
        ordered(id);
        var orderedVersion=service.get(id).order().version();
        expects(409,()->service.closeRemainder(id,new SalesOrderService.CloseInput(orderedVersion,"No remaining demand"),
                "manager",AccountRole.MANAGER));
        var shipmentRequest=new SalesOrderService.ShipmentInput("FIRST",List.of(new SalesOrderService.ShipLine(line,1)),null);
        var shipment=service.ship(id,shipmentRequest,"sales");
        long sale=shipment.lines().getFirst().saleId();
        var invoice=invoiceService.issue(new InvoiceService.IssueRequest(sale,null),"accountant");
        var reviewed=service.get(id).order().version();
        var request=new SalesOrderService.CloseInput(reviewed,"  No remaining demand  ");
        expects(403,()->service.closeRemainder(id,request,"sales",AccountRole.SALES_EXECUTIVE));
        expects(400,()->service.closeRemainder(id,new SalesOrderService.CloseInput(reviewed,"  "),"manager",AccountRole.MANAGER));
        expects(409,()->service.closeRemainder(id,new SalesOrderService.CloseInput(orderedVersion,"No remaining demand"),"manager",AccountRole.MANAGER));
        var closed=service.closeRemainder(id,request,"manager",AccountRole.MANAGER);
        assertThat(closed.order().state()).isEqualTo(State.SHORT_CLOSED);
        assertThat(closed.order().version()).isGreaterThan(reviewed);
        assertThat(service.closeRemainder(id,new SalesOrderService.CloseInput(reviewed,"No remaining demand"),
                "manager",AccountRole.MANAGER)).isEqualTo(closed);
        expects(409,()->service.closeRemainder(id,new SalesOrderService.CloseInput(reviewed,"Different reason"),"manager",AccountRole.MANAGER));
        expects(409,()->service.ship(id,new SalesOrderService.ShipmentInput("SECOND",shipmentRequest.lines(),null),"sales"));
        expects(409,()->service.transition(id,Action.CANCEL,"manager"));
        expects(409,()->service.transition(id,Action.DELIVER,"manager"));
        assertThat(service.ship(id,shipmentRequest,"sales")).isEqualTo(shipment);
        var history=service.shipmentHistory(id,0,10);
        assertThat(history.content()).containsExactly(shipment);
        assertThat(history.progress()).containsExactly(new SalesOrderService.ShipmentProgress(line,1,0,2),
                new SalesOrderService.ShipmentProgress(quote.lines().getLast().id(),0,0,1));
        assertThat(history.closure().closedBy()).isEqualTo("manager");
        assertThat(history.closure().reviewedVersion()).isEqualTo(reviewed);
        assertThat(history.closure().reason()).isEqualTo("No remaining demand");
        var remainder=history.closure().lines().getFirst();
        assertThat(remainder.discount().add(shipment.lines().getFirst().discount())).isEqualByComparingTo("10.00");
        assertThat(remainder.tax().add(shipment.lines().getFirst().tax())).isEqualByComparingTo("52.20");
        assertThat(remainder.total().add(history.closure().lines().getLast().total()).add(shipment.lines().getFirst().total()))
                .isEqualByComparingTo(closed.order().total());
        assertThat(sales.count()).isEqualTo(f.initialSales+1);
        assertThat(moves.balance(p.id,f.warehouse)).isEqualTo(4L);
        assertThat(invoiceService.get(invoice.id())).isEqualTo(invoice);
    }

    private void expects(int status,org.assertj.core.api.ThrowableAssert.ThrowingCallable action){
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode().value()).isEqualTo(status));
    }

    private void ordered(long id) {
        assertThat(service.approve(id, new SalesOrderService.ApprovalRequest(service.get(id).order().version()), "test",AccountRole.MANAGER).order().state()).isEqualTo(State.APPROVED);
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
