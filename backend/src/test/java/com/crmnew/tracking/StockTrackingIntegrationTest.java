package com.crmnew.tracking;

import com.crmnew.catalog.CatalogService;
import com.crmnew.catalog.Product.TrackingMode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:stock-tracking;DB_CLOSE_DELAY=-1", "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.admin-password=integration-password", "crm.jwt-secret=integration-key-not-used-in-production"
})
@AutoConfigureMockMvc
class StockTrackingIntegrationTest {
    @Autowired StockTrackingService tracking;
    @Autowired CatalogService catalog;
    @Autowired MockMvc mvc;

    @Test
    void unauthenticatedInventoryAccessIsBlocked() throws Exception {
        mvc.perform(get("/api/inventory/tracking/products/1/identities")).andExpect(status().isUnauthorized());
    }

    @Test
    void lotTransfersMaintainCanonicalLedgerAndProtectOthersLots() {
        long product = product();
        tracking.enable(product, new StockTrackingService.ModeInput(TrackingMode.LOT));
        assertConflict(() -> catalog.move(new CatalogService.StockInput(product,"BLR",1,CatalogService.Direction.IN,"LEGACY"),"admin"));
        assertConflict(() -> catalog.transfer(new CatalogService.TransferInput(product,"BLR","MUM",1,"LEGACY"),"admin"));

        var a = tracking.register(product,new StockTrackingService.IdentityInput("LOT-A", LocalDate.of(2027,1,10)),"admin");
        var b = tracking.register(product,new StockTrackingService.IdentityInput("LOT-B", null),"admin");
        var in = tracking.post(a.id(),move(StockTrackingService.Operation.IN,"BLR",null,8,"RECEIPT-A"),"admin").getFirst();
        assertConflict(() -> tracking.post(a.id(),move(StockTrackingService.Operation.IN,"BLR",null,8,"RECEIPT-A"),"admin"));
        tracking.post(b.id(),move(StockTrackingService.Operation.IN,"BLR",null,1,"RECEIPT-B"),"admin");
        assertConflict(() -> tracking.post(b.id(),move(StockTrackingService.Operation.OUT,"BLR",null,2,"ISSUE-B"),"admin"));
        var transfer = tracking.post(a.id(),move(StockTrackingService.Operation.TRANSFER,"BLR","MUM",3,"TR-01"),"admin");
        assertEquals(2, transfer.size());
        assertEquals(6,tracking.balance(product,"BLR").quantity());
        assertEquals(3,tracking.balance(product,"MUM").quantity());
        assertTrue(catalog.history(product,0,25).getContent().stream().anyMatch(row -> row.id.equals(in.ledgerId())));
        assertEquals(3,tracking.history(a.id(),0,25).getTotalElements());
    }

    @Test
    void serialCannotBeReceivedTwiceOrMovedInBulk() throws Exception {
        long product = product();
        tracking.enable(product,new StockTrackingService.ModeInput(TrackingMode.SERIAL));
        var serial=tracking.register(product,new StockTrackingService.IdentityInput("SER-11",null),"admin");
        assertConflict(() -> tracking.register(product,new StockTrackingService.IdentityInput(" ser-11 ",null),"admin"));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
            tracking.post(serial.id(),move(StockTrackingService.Operation.IN,"BLR",null,2,"BULK"),"admin")).getStatusCode());

        try (var pool=Executors.newFixedThreadPool(2)) {
            var ready=new CountDownLatch(2);
            var go=new CountDownLatch(1);
            var first=pool.submit(() -> receiveSerial(serial.id(),"BLR",ready,go));
            var second=pool.submit(() -> receiveSerial(serial.id(),"MUM",ready,go));
            assertTrue(ready.await(5,TimeUnit.SECONDS)); go.countDown();
            assertNotEquals(first.get(12,TimeUnit.SECONDS),second.get(12,TimeUnit.SECONDS));
        }
        assertEquals(1,tracking.balance(product,"BLR").quantity()+tracking.balance(product,"MUM").quantity());
        assertEquals(1,tracking.history(serial.id(),0,25).getTotalElements());
        assertConflict(() -> tracking.enable(product,new StockTrackingService.ModeInput(TrackingMode.LOT)));
    }

    @Test
    void countsUseExpectedBalanceAndTrackingDoesNotRelabelLegacyInventory() {
        long product = product();
        catalog.move(new CatalogService.StockInput(product,"WH",9,CatalogService.Direction.IN,"OPEN"),"admin");
        assertConflict(() -> tracking.enable(product,new StockTrackingService.ModeInput(TrackingMode.LOT)));
        var bad = new StockTrackingService.CountInput("WH",8L,7L,"BAD","Unexpected");
        assertConflict(() -> tracking.recordCount(product,bad,"admin"));
        assertEquals(9,tracking.balance(product,"WH").quantity());

        String ref="COUNT-"+UUID.randomUUID();
        var input = new StockTrackingService.CountInput("WH",9L,7L,ref,"Physical recount");
        var one=tracking.recordCount(product,input,"admin");
        assertNotNull(one.ledgerId());
        assertEquals(one.id(),tracking.recordCount(product,input,"admin").id());
        assertEquals(7,tracking.balance(product,"WH").quantity());
        assertEquals(2,catalog.history(product,0,25).getTotalElements());
        assertEquals(1,tracking.counts(product,0,25).getTotalElements());

        var noChange = tracking.recordCount(product,new StockTrackingService.CountInput("WH",7L,7L,"COUNT-"+UUID.randomUUID(),"Verified"),"admin");
        assertNull(noChange.ledgerId());
        assertEquals(2,catalog.history(product,0,25).getTotalElements());

        catalog.move(new CatalogService.StockInput(product,"WH",7,CatalogService.Direction.OUT,"ISSUE"),"admin");
        tracking.enable(product,new StockTrackingService.ModeInput(TrackingMode.LOT));
        assertConflict(() -> tracking.recordCount(product,new StockTrackingService.CountInput("WH",0L,1L,"COUNT-"+UUID.randomUUID(),"Not identified"),"admin"));
        assertEquals(0,tracking.balance(product,"WH").quantity());
        assertEquals(3,catalog.history(product,0,25).getTotalElements());
    }

    @Test
    void identityCountIsAuditedAndReconcilesBothLedgers(){
        long product=product();
        tracking.enable(product,new StockTrackingService.ModeInput(TrackingMode.LOT));
        var a=tracking.register(product,new StockTrackingService.IdentityInput("COUNT-A",null),"inventory");
        var b=tracking.register(product,new StockTrackingService.IdentityInput("COUNT-B",null),"inventory");
        tracking.postManual(a.id(),move(StockTrackingService.Operation.IN,"BLR",null,5,"COUNT-OPEN-A"),"inventory");
        tracking.postManual(b.id(),move(StockTrackingService.Operation.IN,"BLR",null,2,"COUNT-OPEN-B"),"inventory");
        var original=tracking.identityBalance(a.id(),"BLR");
        assertEquals(5,original.quantity());
        var req=new StockTrackingService.CountInput("BLR",5L,3L,"COUNT-TRACE-1","Recount",original.reviewedTraceId());
        var result=tracking.recordIdentityCount(a.id(),req,"inventory");
        assertEquals(result,tracking.recordIdentityCount(a.id(),req,"inventory"));
        assertConflict(()->tracking.recordIdentityCount(b.id(),req,"inventory"));
        assertConflict(()->tracking.recordIdentityCount(a.id(),new StockTrackingService.CountInput("BLR",5L,2L,
                "COUNT-TRACE-2","Stale review",original.reviewedTraceId()),"inventory"));
        assertEquals(5,tracking.balance(product,"BLR").quantity());
        assertEquals(3,tracking.identityBalance(a.id(),"BLR").quantity());
        assertEquals(2,tracking.identityBalance(b.id(),"BLR").quantity());
        assertEquals(0,tracking.counts(product,0,25).getTotalElements());
        assertEquals(1,tracking.identityCounts(a.id(),0,25).getTotalElements());
        assertEquals(-2,catalog.history(product,0,25).getContent().stream()
            .filter(r->r.id.equals(result.ledgerId())).findFirst().orElseThrow().quantity);
    }

    @Test
    void publicMovesAndPositiveCountCannotReintroduceExpiredLots(){
        long product=product();
        tracking.enable(product,new StockTrackingService.ModeInput(TrackingMode.LOT));
        var expired=tracking.register(product,new StockTrackingService.IdentityInput("EXPIRED",
                LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).minusDays(1)),"inventory");
        // Internal fixture reproduces inventory that was posted before the expiry date.
        tracking.post(expired.id(),move(StockTrackingService.Operation.IN,"BLR",null,2,"OLD-LOT"),"fixture");
        assertConflict(()->tracking.postManual(expired.id(),move(StockTrackingService.Operation.IN,"BLR",null,1,"NEW-LOT"),"inventory"));
        assertConflict(()->tracking.postManual(expired.id(),move(StockTrackingService.Operation.TRANSFER,"BLR","MUM",1,"TRANSFER-LOT"),"inventory"));
        assertConflict(()->tracking.recordIdentityCount(expired.id(),new StockTrackingService.CountInput("BLR",2L,3L,
                "COUNT-EXPIRY","Count changed",tracking.identityBalance(expired.id(),"BLR").reviewedTraceId()),"inventory"));
        tracking.postManual(expired.id(),move(StockTrackingService.Operation.OUT,"BLR",null,1,"DISCARD-LOT"),"inventory");
        assertEquals(1,tracking.identityBalance(expired.id(),"BLR").quantity());
        assertEquals(0,tracking.identityBalance(expired.id(),"MUM").quantity());
    }

    private boolean receiveSerial(long identity,String wh,CountDownLatch ready,CountDownLatch go) throws Exception {
        ready.countDown();
        if(!go.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("No concurrent start");
        try { tracking.post(identity,move(StockTrackingService.Operation.IN,wh,null,1,"SER-"+wh),"admin"); return true; }
        catch(ResponseStatusException ex) { assertEquals(HttpStatus.CONFLICT,ex.getStatusCode()); return false; }
    }

    private long product() {
        return catalog.create(new CatalogService.ProductInput("T-"+UUID.randomUUID(),"Tracked test item",null,null,null,null,
            new BigDecimal("20.00"),new BigDecimal("10.00"),BigDecimal.ZERO,0,true,null)).id();
    }
    private StockTrackingService.MoveInput move(StockTrackingService.Operation op,String from,String to,long qty,String ref) {
        return new StockTrackingService.MoveInput(op,from,to,qty,ref);
    }
    private static void assertConflict(org.junit.jupiter.api.function.Executable test) {
        assertEquals(HttpStatus.CONFLICT,assertThrows(ResponseStatusException.class,test).getStatusCode());
    }
}
