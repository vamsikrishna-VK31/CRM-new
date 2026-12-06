package com.crmnew.tracking;

import com.crmnew.catalog.*;
import com.crmnew.contacts.*;
import com.crmnew.orders.SalesOrderService;
import com.crmnew.orders.SalesOrder.State;
import com.crmnew.sales.*;
import com.crmnew.security.AccountRole;
import com.crmnew.salesreturns.SalesReturnService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(properties={"spring.jpa.hibernate.ddl-auto=create-drop","spring.flyway.enabled=false"})
@Import({SalesOrderService.class,SaleService.class,CatalogService.class,StockTrackingService.class,SalesReturnService.class})
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Transactional(propagation=Propagation.NOT_SUPPORTED)
class TrackedSalesWorkflowTest {
    @Autowired SalesOrderService orders;
    @Autowired SaleService sales;
    @Autowired SaleRepository saleRows;
    @Autowired SalesReturnService returns;
    @Autowired ProductRepository products;
    @Autowired ContactRepository contacts;
    @Autowired CatalogService catalog;
    @Autowired StockTrackingService tracking;
    @Autowired StockTraceRepository traces;
    @Autowired StockMovementRepository ledger;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void lotOptionsAreScopedAndARealDeliveryIssuesTheExactLedgerAndTraceOnce() {
        String warehouse=reference();
        Product lot=product(Product.TrackingMode.LOT);
        Product other=product(Product.TrackingMode.LOT);
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Kolkata"));
        long a=receive(lot,warehouse,"A",3,today.plusDays(1));
        long b=receive(lot,warehouse,"B",4,null);
        long expired=receive(lot,warehouse,"EXPIRED",2,today.minusDays(1));
        long backup=receive(lot,"BACKUP","BACKUP",2,null);
        long alien=receive(other,warehouse,"OTHER",7,null);
        long customer=customer();
        var order=ordered(customer,warehouse,new SalesOrderService.Items(lot.id,5));
        var line=order.lines().getFirst();
        assertThat(line.trackingMode()).isEqualTo(Product.TrackingMode.LOT);
        assertThat(orders.allocationOptions(order.order().id(),line.id(),0,1).totalPages()).isEqualTo(2);
        assertThat(orders.allocationOptions(order.order().id(),line.id(),0,10).content())
                .extracting(StockTrackingService.AllocationOption::identityId).containsExactly(a,b);
        var foreign=ordered(customer,warehouse,new SalesOrderService.Items(other.id,5));
        fails(404,()->orders.allocationOptions(order.order().id(),foreign.lines().getFirst().id(),0,10));
        fails(409,()->deliver(order));
        fails(409,()->deliver(order,allocation(line.id(),a,4)));
        fails(400,()->deliver(order,allocation(line.id(),alien,5)));
        fails(409,()->deliver(order,allocation(line.id(),expired,1),allocation(line.id(),b,4)));
        fails(409,()->deliver(order,allocation(line.id(),backup,1),allocation(line.id(),b,4)));
        fails(400,()->deliver(order,allocation(line.id(),a,1),allocation(line.id(),a,1),allocation(line.id(),b,3)));

        long historicalSales=saleRows.count();
        long movementCount=ledger.count();
        var delivered=deliver(order,allocation(line.id(),a,3),allocation(line.id(),b,2));
        assertThat(delivered.order().state()).isEqualTo(State.DELIVERED);
        assertThat(delivered.lines().getFirst().allocations()).hasSize(2);
        assertThat(delivered.lines().getFirst().allocations()).extracting(SalesOrderService.AllocationView::identityId).containsExactly(a,b);
        assertThat(delivered.lines().getFirst().allocations()).allSatisfy(link->{
            assertThat(ledger.findById(link.ledgerId()).orElseThrow().quantity).isEqualTo(-link.quantity());
            assertThat(ledger.findById(link.ledgerId()).orElseThrow().warehouse).isEqualTo(warehouse);
        });
        assertThat(saleRows.count()).isEqualTo(historicalSales+1);
        assertThat(ledger.count()).isEqualTo(movementCount+2);
        assertThat(ledger.balance(lot.id,warehouse)).isEqualTo(4);
        assertThat(traces.warehouseTotal(lot.id,warehouse)).isEqualTo(4);
        assertThat(traces.balance(a,warehouse)).isZero();
        assertThat(traces.balance(b,warehouse)).isEqualTo(2);
        assertThat(orders.get(order.order().id()).lines().getFirst().allocations()).hasSize(2);
        long posted=delivered.lines().getFirst().postedSaleId();
        fails(409,()->returns.post(new SalesReturnService.PostReturn(posted,1,reference(),"Tracked goods"),"accountant"));
        assertThat(returns.totals(posted).getQuantity()).isZero();
        fails(409,()->deliver(order,allocation(line.id(),a,3),allocation(line.id(),b,2)));
        assertThat(saleRows.count()).isEqualTo(historicalSales+1);
    }

    @Test
    void aLaterLineFailureRollsBackSerialReleaseAndTrackedSale() {
        String warehouse=reference();
        Product serial=product(Product.TrackingMode.SERIAL);
        long id=receive(serial,warehouse,"SER-1",1,null);
        long nextSerial=receive(serial,warehouse,"SER-2",1,null);
        Product regular=product(Product.TrackingMode.NONE);
        long customer=customer();
        var order=ordered(customer,warehouse,new SalesOrderService.Items(serial.id,2),new SalesOrderService.Items(regular.id,1));
        long line=order.lines().getFirst().id();
        long count=saleRows.count(),movementCount=ledger.count();
        fails(400,()->deliver(order,allocation(line,id,2)));
        fails(409,()->sales.post(new SaleService.SaleInput(reference(),customer,serial.id,warehouse,1),"sales"));
        fails(409,()->deliver(order,allocation(line,id,1),allocation(line,nextSerial,1)));
        assertThat(saleRows.count()).isEqualTo(count);
        assertThat(ledger.count()).isEqualTo(movementCount);
        assertThat(traces.balance(id,warehouse)).isEqualTo(1);
        assertThat(traces.balance(nextSerial,warehouse)).isEqualTo(1);
        assertThat(orders.get(order.order().id()).order().state()).isEqualTo(State.ORDERED);
        assertThat(orders.get(order.order().id()).lines()).allSatisfy(l->assertThat(l.allocations()).isEmpty());
        catalog.move(new CatalogService.StockInput(regular.id,warehouse,1,CatalogService.Direction.IN,reference()),"inventory");
        var success=deliver(order,allocation(line,id,1),allocation(line,nextSerial,1));
        assertThat(success.order().state()).isEqualTo(State.DELIVERED);
        assertThat(success.lines().getFirst().allocations()).hasSize(2);
        assertThat(success.lines().getLast().allocations()).isEmpty();
        assertThat(ledger.balance(serial.id,warehouse)).isZero();
        assertThat(traces.total(id)).isZero();
        assertThat(ledger.balance(regular.id,warehouse)).isZero();
        assertThat(saleRows.count()).isEqualTo(count+2);
    }

    @Test
    void simultaneousDifferentCustomersCannotAllocateTheSameSerial() throws Exception {
        String warehouse=reference();
        Product serial=product(Product.TrackingMode.SERIAL);
        long serialId=receive(serial,warehouse,"SHARED-SERIAL",1,null);
        var first=ordered(customer(),warehouse,new SalesOrderService.Items(serial.id,1));
        var second=ordered(customer(),warehouse,new SalesOrderService.Items(serial.id,1));
        long before=saleRows.count();
        var ready=new CountDownLatch(2);
        var gate=new CountDownLatch(1);
        try (var workers=Executors.newFixedThreadPool(2)){
            var f=workers.submit(()->compete(first,serialId,ready,gate));
            var s=workers.submit(()->compete(second,serialId,ready,gate));
            boolean bothReady=ready.await(4,TimeUnit.SECONDS);
            gate.countDown();
            assertThat(bothReady).isTrue();
            assertThat(List.of(f.get(10,TimeUnit.SECONDS),s.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        }
        assertThat(saleRows.count()).isEqualTo(before+1);
        assertThat(traces.total(serialId)).isZero();
        assertThat(ledger.balance(serial.id,warehouse)).isZero();
        assertThat(List.of(orders.get(first.order().id()).order().state(),orders.get(second.order().id()).order().state()))
                .containsExactlyInAnyOrder(State.DELIVERED,State.ORDERED);
    }

    @Test
    void trackedCustomerReturnUsesOriginalLotsAndAnExactReplay() {
        String warehouse=reference();
        Product lot=product(Product.TrackingMode.LOT);
        long a=receive(lot,warehouse,"CUSTOMER-A",2,null);
        long b=receive(lot,warehouse,"CUSTOMER-B",2,null);
        var order=ordered(customer(),warehouse,new SalesOrderService.Items(lot.id,3));
        long line=order.lines().getFirst().id();
        long sale=deliver(order,allocation(line,a,2),allocation(line,b,1)).lines().getFirst().postedSaleId();
        var options=returns.options(sale,0,20);
        assertThat(options.tracked()).isTrue();
        assertThat(options.options().getTotalElements()).isEqualTo(2);
        var first=options.options().getContent().getFirst();
        var last=options.options().getContent().getLast();
        var left=new SalesReturnService.SelectedAllocation(first.sourceAllocationId(),1);
        var right=new SalesReturnService.SelectedAllocation(last.sourceAllocationId(),1);
        fails(400,()->credit(sale,1,reference(),List.of(left,right)));
        fails(409,()->credit(sale,1,reference(),List.of(new SalesReturnService.SelectedAllocation(Long.MAX_VALUE,1))));
        String reference=reference();
        var posted=credit(sale,2,reference,List.of(right,left));
        assertThat(credit(sale,2,reference,List.of(left,right))).isEqualTo(posted);
        assertThat(returns.get(posted.id())).isEqualTo(posted);
        assertThat(posted.allocations()).hasSize(2);
        assertThat(posted.allocations()).allSatisfy(link->{
            assertThat(ledger.findById(link.outboundMovementId()).orElseThrow().quantity).isLessThan(0);
            assertThat(ledger.findById(link.inboundMovementId()).orElseThrow().quantity).isEqualTo(1);
        });
        assertThat(ledger.balance(lot.id,warehouse)).isEqualTo(3);
        assertThat(traces.warehouseTotal(lot.id,warehouse)).isEqualTo(3);
        assertThat(returns.options(sale,0,1).options().getContent().getFirst().remainingQuantity()).isEqualTo(1);
        fails(409,()->credit(sale,1,reference(),List.of(right)));
        credit(sale,1,reference(),List.of(left));
        assertThat(returns.options(sale,0,20).options()).isEmpty();
        assertThat(saleRows.findById(sale).orElseThrow().credited).isEqualByComparingTo("88.50");
        assertThat(ledger.balance(lot.id,warehouse)).isEqualTo(4);
    }

    @Test
    void staleSerialInSameRequestRollsBackAnOtherwiseValidCustomerReturn() {
        String warehouse=reference();
        Product serial=product(Product.TrackingMode.SERIAL);
        long first=receive(serial,warehouse,"FIRST",1,null);
        long stale=receive(serial,warehouse,"STALE",1,null);
        var order=ordered(customer(),warehouse,new SalesOrderService.Items(serial.id,2));
        long line=order.lines().getFirst().id();
        long sale=deliver(order,allocation(line,first,1),allocation(line,stale,1)).lines().getFirst().postedSaleId();
        var options=returns.options(sale,0,20).options().getContent();
        tracking.post(stale,new StockTrackingService.MoveInput(StockTrackingService.Operation.IN,warehouse,null,1,reference()),"inventory");
        tracking.post(stale,new StockTrackingService.MoveInput(StockTrackingService.Operation.OUT,warehouse,null,1,reference()),"inventory");
        long before=ledger.count();
        var selection=options.stream().map(a->new SalesReturnService.SelectedAllocation(a.sourceAllocationId(),1)).toList();
        fails(409,()->credit(sale,2,reference(),selection));
        assertThat(ledger.count()).isEqualTo(before);
        assertThat(returns.totals(sale).getQuantity()).isZero();
        assertThat(traces.total(first)).isZero();
        assertThat(saleRows.findById(sale).orElseThrow().credited).isEqualByComparingTo("0.00");
        credit(sale,1,reference(),List.of(selection.getFirst()));
        assertThat(traces.total(first)).isEqualTo(1);
    }

    private SalesReturnService.ReturnView credit(long sale,long quantity,String reference,
                                                  List<SalesReturnService.SelectedAllocation> choices){
        return returns.post(new SalesReturnService.PostReturn(sale,quantity,reference,"Sellable customer goods",choices),"accountant");
    }

    @Test
    void partialShipmentsCanReuseALotButEachSaleReturnsItsOwnAllocation() {
        String warehouse=reference();
        Product lot=product(Product.TrackingMode.LOT);
        long identity=receive(lot,warehouse,"ORDER-LOT",3,null);
        var quote=orders.quote(new SalesOrderService.QuoteRequest(customer(),warehouse,
                List.of(new SalesOrderService.Items(lot.id,3,new BigDecimal("1.01")))),"sales");
        long order=quote.order().id();
        long line=quote.lines().getFirst().id();
        orders.approve(order,new SalesOrderService.ApprovalRequest(quote.order().version()),"manager",AccountRole.MANAGER);
        orders.transition(order,SalesOrderService.Action.ORDER,"sales");

        String ref=reference();
        var in=new SalesOrderService.ShipmentInput(ref,List.of(new SalesOrderService.ShipLine(line,1)),List.of(allocation(line,identity,1)));
        var first=orders.ship(order,in,"sales");
        assertThat(orders.ship(order,in,"sales")).isEqualTo(first);
        assertThat(orders.get(order).order().state()).isEqualTo(State.PARTIAL);
        assertThat(orders.shipmentHistory(order,0,10).progress().getFirst().remaining()).isEqualTo(2);
        fails(409,()->orders.transition(order,SalesOrderService.Action.CANCEL,"sales"));
        fails(409,()->orders.transition(order,SalesOrderService.Action.DELIVER,"sales"));
        fails(409,()->orders.ship(order,new SalesOrderService.ShipmentInput(ref,
                List.of(new SalesOrderService.ShipLine(line,2)),List.of(allocation(line,identity,2))),"sales"));
        fails(409,()->orders.ship(order,new SalesOrderService.ShipmentInput(reference(),
                List.of(new SalesOrderService.ShipLine(line,3)),List.of(allocation(line,identity,3))),"sales"));

        Product changed=products.findById(lot.id).orElseThrow();
        changed.unitPrice=new BigDecimal("48.00");changed.taxRate=new BigDecimal("12.00");products.saveAndFlush(changed);

        var second=orders.ship(order,new SalesOrderService.ShipmentInput(reference(),
                List.of(new SalesOrderService.ShipLine(line,2)),List.of(allocation(line,identity,2))),"sales");
        assertThat(orders.get(order).order().state()).isEqualTo(State.DELIVERED);
        assertThat(orders.ship(order,in,"sales")).isEqualTo(first);
        var a=first.lines().getFirst();var b=second.lines().getFirst();
        assertThat(a.tax().add(b.tax())).isEqualByComparingTo(quote.order().tax());
        assertThat(a.total().add(b.total())).isEqualByComparingTo(quote.order().total());
        assertThat(a.discount().add(b.discount())).isEqualByComparingTo("1.01");
        assertThat(ledger.balance(lot.id,warehouse)).isZero();
        var source1=returns.options(a.saleId(),0,10).options().getContent().getFirst();
        var source2=returns.options(b.saleId(),0,10).options().getContent().getFirst();
        assertThat(source1.sourceAllocationId()).isNotEqualTo(source2.sourceAllocationId());
        fails(409,()->credit(a.saleId(),1,reference(),List.of(new SalesReturnService.SelectedAllocation(source2.sourceAllocationId(),1))));
        credit(a.saleId(),1,reference(),List.of(new SalesReturnService.SelectedAllocation(source1.sourceAllocationId(),1)));
        assertThat(returns.options(b.saleId(),0,10).options().getContent().getFirst().remainingQuantity()).isEqualTo(2);
    }

    @Test
    void multiLineFailedShipmentRollsBackEarlierLineAndReferenceCanBeRetried() {
        Product one=product(Product.TrackingMode.NONE), next=product(Product.TrackingMode.NONE);
        String warehouse=reference();
        catalog.move(new CatalogService.StockInput(one.id,warehouse,2,CatalogService.Direction.IN,reference()),"inventory");
        var order=ordered(customer(),warehouse,new SalesOrderService.Items(one.id,2),new SalesOrderService.Items(next.id,2));
        long id=order.order().id();
        var list=order.lines().stream().map(l->new SalesOrderService.ShipLine(l.id(),1)).toList();
        var request=new SalesOrderService.ShipmentInput(reference(),list,List.of());
        long before=saleRows.count();
        fails(409,()->orders.ship(id,request,"sales"));
        assertThat(saleRows.count()).isEqualTo(before);
        assertThat(ledger.balance(one.id,warehouse)).isEqualTo(2);
        assertThat(orders.shipmentHistory(id,0,10).content()).isEmpty();
        catalog.move(new CatalogService.StockInput(next.id,warehouse,2,CatalogService.Direction.IN,reference()),"inventory");
        var success=orders.ship(id,new SalesOrderService.ShipmentInput(request.reference(),list.reversed(),List.of()),"sales");
        assertThat(orders.ship(id,request,"sales")).isEqualTo(success);
        assertThat(success.lines()).hasSize(2);
        assertThat(orders.shipmentHistory(id,0,10).progress()).allSatisfy(progress->assertThat(progress.shipped()).isEqualTo(1));
    }

    @Test
    void directSaleRetainsExactReturnProvenanceAndQuarantineNeverAddsSellableStock() {
        String warehouse=reference();
        Product serial=product(Product.TrackingMode.SERIAL);
        long one=receive(serial,warehouse,"DIRECT-1",1,null);
        long two=receive(serial,warehouse,"DIRECT-2",1,null);
        long customer=customer();
        var choices=List.of(new SaleService.DirectAllocation(one,1),new SaleService.DirectAllocation(two,1));
        assertThat(sales.directOptions(serial.id,warehouse,0,10).options()).hasSize(2);
        long oldSales=saleRows.count(),oldMoves=ledger.count();
        fails(400,()->sales.post(new SaleService.SaleInput(reference(),customer,serial.id,warehouse,2,List.of(choices.getFirst())),"sales"));
        fails(400,()->sales.post(new SaleService.SaleInput(reference(),customer,serial.id,warehouse,2,List.of(choices.getFirst(),choices.getFirst())),"sales"));
        assertThat(saleRows.count()).isEqualTo(oldSales);
        assertThat(ledger.count()).isEqualTo(oldMoves);
        Sale sale=sales.post(new SaleService.SaleInput(reference(),customer,serial.id,warehouse,2,choices),"sales");
        var originals=returns.options(sale.id,0,10).options().getContent();
        assertThat(originals).extracting(SalesReturnService.ReturnOption::code).containsExactly("DIRECT-1","DIRECT-2");
        var selection=new SalesReturnService.SelectedAllocation(originals.getFirst().sourceAllocationId(),1);
        String ref=reference();
        var request=new SalesReturnService.PostReturn(sale.id,1,ref,"Damaged packaging",List.of(selection),
                SalesReturnService.Disposition.QUARANTINED);
        var result=returns.post(request,"finance");
        assertThat(returns.post(request,"finance")).isEqualTo(result);
        assertThat(result.productCost()).isEqualByComparingTo("0.00");
        assertThat(result.allocations().getFirst().inboundMovementId()).isNull();
        assertThat(result.allocations().getFirst().outboundMovementId()).isEqualTo(originals.getFirst().outboundMovementId());
        assertThat(result.disposition()).isEqualTo(SalesReturnService.Disposition.QUARANTINED);
        assertThat(ledger.balance(serial.id,warehouse)).isZero();
        assertThat(returns.options(sale.id,0,10,true).options()).hasSize(1);
        fails(409,()->tracking.postManual(one,new StockTrackingService.MoveInput(StockTrackingService.Operation.IN,
                warehouse,null,1,reference()),"inventory"));
        var held=tracking.quarantined(serial.id,0,10).getContent().getFirst();
        var disposal=new StockTrackingService.DisposalInput(reference(),"Already destroyed outside system");
        var recorded=tracking.recordDisposal(held.id(),disposal,"inventory");
        assertThat(tracking.recordDisposal(held.id(),disposal,"inventory")).isEqualTo(recorded);
        assertThat(tracking.quarantined(serial.id,0,10)).isEmpty();
        assertThat(tracking.disposalHistory(serial.id,0,10)).hasSize(1);
        assertThat(ledger.count()).isEqualTo(oldMoves+2);
        fails(409,()->tracking.recordIdentityCount(one,new StockTrackingService.CountInput(warehouse,0L,1L,
                 reference(),"Attempt to restock disposed serial",tracking.identityBalance(one,warehouse).reviewedTraceId()),"inventory"));
        var secondReturn=credit(sale.id,1,reference(),List.of(new SalesReturnService.SelectedAllocation(originals.getLast().sourceAllocationId(),1)));
        assertThat(secondReturn.allocations().getFirst().inboundMovementId()).isNotNull();
        assertThat(ledger.balance(serial.id,warehouse)).isEqualTo(1);
    }

    @Test
    void expiredOriginalLotMayBeQuarantinedButNeverRestocked() {
        String warehouse=reference(),code="EXPIRES-LATER";
        Product lot=product(Product.TrackingMode.LOT);
        long id=receive(lot,warehouse,code,1,LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(2));
        var ordered=ordered(customer(),warehouse,new SalesOrderService.Items(lot.id,1));
        long sale=deliver(ordered,allocation(ordered.lines().getFirst().id(),id,1)).lines().getFirst().postedSaleId();
        jdbc.update("update crm_stock_identity set expiry_date=? where id=?",java.sql.Date.valueOf(LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1)),id);
        assertThat(returns.options(sale,0,10).options()).isEmpty();
        var expired=returns.options(sale,0,10,true).options().getContent().getFirst();
        var selected=List.of(new SalesReturnService.SelectedAllocation(expired.sourceAllocationId(),1));
        fails(409,()->credit(sale,1,reference(),selected));
        var quarantined=returns.post(new SalesReturnService.PostReturn(sale,1,reference(),"Expired lot",
                selected,SalesReturnService.Disposition.QUARANTINED),"finance");
        assertThat(quarantined.productCost()).isEqualByComparingTo("0.00");
        assertThat(ledger.balance(lot.id,warehouse)).isZero();
    }

    private int compete(SalesOrderService.OrderDetail order,long serialId,CountDownLatch ready,CountDownLatch gate) throws InterruptedException {
        ready.countDown();
        if(!gate.await(6,TimeUnit.SECONDS))throw new IllegalStateException("Thread never received start gate");
        try{
            deliver(order,allocation(order.lines().getFirst().id(),serialId,1));
            return 200;
        }catch(ResponseStatusException expected){
            return expected.getStatusCode().value();
        }
    }

    private SalesOrderService.OrderDetail ordered(long customer,String warehouse,SalesOrderService.Items... lines){
        var quote=orders.quote(new SalesOrderService.QuoteRequest(customer,warehouse,List.of(lines)),"sales");
        long id=quote.order().id();
        orders.approve(id,new SalesOrderService.ApprovalRequest(quote.order().version()),"manager",AccountRole.MANAGER);
        return orders.transition(id,SalesOrderService.Action.ORDER,"sales");
    }
    private SalesOrderService.OrderDetail deliver(SalesOrderService.OrderDetail order,SalesOrderService.AllocationInput... rows){
        return orders.deliverOrder(order.order().id(),new SalesOrderService.DeliveryRequest(List.of(rows)),"sales");
    }
    private SalesOrderService.AllocationInput allocation(long line,long identity,long quantity){
        return new SalesOrderService.AllocationInput(line,identity,quantity);
    }
    private Product product(Product.TrackingMode mode){
        Product p=new Product();p.sku=reference();p.name=p.sku;
        p.unitPrice=new BigDecimal("25.00");p.unitCost=new BigDecimal("9.00");p.taxRate=new BigDecimal("18.00");
        products.saveAndFlush(p);
        if(mode!=Product.TrackingMode.NONE)tracking.enable(p.id,new StockTrackingService.ModeInput(mode));
        return p;
    }
    private long receive(Product p,String warehouse,String code,long quantity,LocalDate expires){
        var identity=tracking.register(p.id,new StockTrackingService.IdentityInput(code,expires),"inventory");
        tracking.post(identity.id(),new StockTrackingService.MoveInput(StockTrackingService.Operation.IN,warehouse,null,quantity,reference()),"inventory");
        return identity.id();
    }
    private long customer(){
        var c=new Contact();c.kind=Contact.Kind.CUSTOMER;c.name="Tracked inventory customer";contacts.saveAndFlush(c);return c.id;
    }
    private static String reference(){return UUID.randomUUID().toString().toUpperCase(Locale.ROOT);}
    private void fails(int code,org.assertj.core.api.ThrowableAssert.ThrowingCallable action){
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(code));
    }
}
