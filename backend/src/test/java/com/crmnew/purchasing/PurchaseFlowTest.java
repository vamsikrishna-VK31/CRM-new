package com.crmnew.purchasing;

import com.crmnew.catalog.CatalogService;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.catalog.StockMovementRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
    "spring.datasource.url=jdbc:h2:mem:purchase-workflow;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.admin-password=integration-password",
    "crm.jwt-secret=integration-key-not-used-in-production"
})
@AutoConfigureMockMvc
class PurchaseFlowTest {
    @Autowired PurchaseService purchases;
    @Autowired PurchaseReturnService returns;
    @Autowired PurchaseReceiptService receipts;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired CatalogService catalog;
    @Autowired StockMovementRepository movements;
    @Autowired ProductRepository products;
    @Autowired MockMvc mvc;

    @Test
    void anonymousUsersCannotReadVendorOrPurchaseData() throws Exception {
        mvc.perform(get("/api/vendors")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/purchases")).andExpect(status().isUnauthorized());
    }

    @Test
    void multilineReceiptAddsStockExactlyOnceAndPreservesPurchaseCost() {
        long a = addProduct();
        long b = addProduct();
        String warehouse = "BLR-" + shortKey();
        var result = draft(warehouse, line(b, 3), line(a, 5));
        long id = result.order().id();
        String normalizedWarehouse = warehouse.toUpperCase(java.util.Locale.ROOT);
        assertEquals("DRAFT", result.order().status());
        assertEquals(new BigDecimal("80.00"), result.order().subtotal());
        assertEquals(0, movements.balance(a, normalizedWarehouse));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> purchases.receive(id, "admin")).getStatusCode());
        assertEquals("ORDERED", purchases.order(id).order().status());
        assertEquals("RECEIVED", purchases.receive(id, "admin").order().status());
        assertEquals(5, movements.balance(a, normalizedWarehouse));
        assertEquals(3, movements.balance(b, normalizedWarehouse));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> purchases.receive(id, "admin")).getStatusCode());
        assertEquals(5, movements.balance(a, normalizedWarehouse));
        assertEquals(3, movements.balance(b, normalizedWarehouse));
        assertEquals(List.of(b, a), purchases.detail(id).lines().stream().map(PurchaseService.LineView::productId).toList());
    }

    @Test
    void failedReceiptRollsBackAllStockEvenAfterFirstLineWasProcessed() {
        long a = addProduct();
        long b = addProduct();
        String warehouse = "BLR-" + shortKey();
        String normalizedWarehouse = warehouse.toUpperCase(java.util.Locale.ROOT);
        long id = draft(warehouse, line(a, 2), line(b, 1)).order().id();
        purchases.order(id);

        var inactive = products.findById(b).orElseThrow();
        inactive.active = false;
        products.saveAndFlush(inactive);

        assertEquals(HttpStatus.CONFLICT,
            assertThrows(ResponseStatusException.class, () -> purchases.receive(id, "admin")).getStatusCode());
        assertEquals(0, movements.balance(a, normalizedWarehouse));
        assertEquals(0, movements.balance(b, normalizedWarehouse));
        assertEquals("ORDERED", purchases.detail(id).order().status());
    }

    @Test
    void concurrentReceiptRequestsDoNotDoubleStock() throws Exception {
        long product = addProduct();
        String warehouse = "BLR-" + shortKey();
        long id = draft(warehouse, line(product, 3)).order().id();
        purchases.order(id);

        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            java.util.concurrent.Callable<HttpStatus> receive = () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Receipt start not signalled");
                try {
                    purchases.receive(id, "admin");
                    return HttpStatus.OK;
                } catch (ResponseStatusException ex) {
                    return HttpStatus.valueOf(ex.getStatusCode().value());
                }
            };
            var f1 = pool.submit(receive);
            var f2 = pool.submit(receive);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            var results = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter(HttpStatus.OK::equals).count());
            assertEquals(1, results.stream().filter(HttpStatus.CONFLICT::equals).count());
        }
        assertEquals(3, movements.balance(product, warehouse.toUpperCase(java.util.Locale.ROOT)));
    }

    @Test
    void rejectsDuplicateProductsInOneDraft() {
        long a = addProduct();
        assertEquals(HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () -> draft("BLR", line(a, 2), line(a, 1))).getStatusCode());
    }

    @Test
    void exactReturnRetryIsIdempotentAndExcessReturnIsRejected() {
        long product = addProduct();
        String warehouse = "BLR-" + shortKey().toUpperCase(java.util.Locale.ROOT);
        long id = draft(warehouse, line(product, 5)).order().id();
        assertEquals(HttpStatus.CONFLICT,
            assertThrows(ResponseStatusException.class, () -> returns.post(id, returnRequest("RT-NEW-" + shortKey(), product, 1), "admin")).getStatusCode());
        purchases.order(id);
        purchases.receive(id, "admin");

        String reference = "RT-" + shortKey();
        var input = returnRequest(reference, product, 2);
        var first = returns.post(id, input, "admin");
        assertEquals(first.id(), returns.post(id, input, "admin").id());
        assertEquals(new BigDecimal("20.00"), first.subtotal());
        assertEquals(3, movements.balance(product, warehouse));
        assertEquals(1, returns.list(id, 0, 25).getTotalElements());
        var detail = purchases.detail(id);
        assertEquals(new BigDecimal("50.00"), detail.order().subtotal());
        assertEquals(2, detail.lines().getFirst().returnedQuantity());
        assertEquals(3, detail.lines().getFirst().returnableQuantity());

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
            () -> returns.post(id, returnRequest(reference, product, 1), "admin")).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
            () -> returns.post(id, returnRequest("RT-EXCESS-" + shortKey(), product, 4), "admin")).getStatusCode());
        assertEquals(3, movements.balance(product, warehouse));
    }

    @Test
    void returnRollsBackRecordAndEarlierStockDeductionWhenSecondProductIsUnavailable() {
        long a = addProduct();
        long b = addProduct();
        String warehouse = "BLR-" + shortKey().toUpperCase(java.util.Locale.ROOT);
        long id = draft(warehouse, line(a, 2), line(b, 2)).order().id();
        purchases.order(id);
        purchases.receive(id, "admin");
        catalog.move(new CatalogService.StockInput(b, warehouse, 2, CatalogService.Direction.OUT, "USED"), "admin");

        var input = new PurchaseReturnService.ReturnInput("RT-" + shortKey(), "Incorrect items",
            List.of(new PurchaseReturnService.ReturnLineInput(a, 1), new PurchaseReturnService.ReturnLineInput(b, 1)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
            () -> returns.post(id, input, "admin")).getStatusCode());
        assertEquals(2, movements.balance(a, warehouse));
        assertEquals(0, movements.balance(b, warehouse));
        assertEquals(0, returns.list(id, 0, 25).getTotalElements());
        assertEquals(0, purchases.detail(id).lines().getFirst().returnedQuantity());

        catalog.move(new CatalogService.StockInput(b, warehouse, 1, CatalogService.Direction.IN, "RESTOCK"), "admin");
        assertNotNull(returns.post(id, input, "admin"));
        assertEquals(1, movements.balance(a, warehouse));
    }

    private PurchaseReturnService.ReturnInput returnRequest(String reference, long product, long quantity) {
        return new PurchaseReturnService.ReturnInput(reference, "Incorrect items",
            List.of(new PurchaseReturnService.ReturnLineInput(product, quantity)));
    }

    @Test
    void partialReceiptAndReturnRespectPhysicalQuantityAndFinalReceiptOnlyBooksRemainder() {
        long a=addProduct(), b=addProduct();
        String warehouse="BLR-"+shortKey().toUpperCase(java.util.Locale.ROOT);
        long id=draft(warehouse,line(a,5),line(b,2)).order().id();
        purchases.order(id);
        var request=shipment("SUP-"+shortKey(),a,2);
        var partial=receipts.receive(id,request,"admin");
        assertEquals(partial.id(),receipts.receive(id,request,"admin").id());
        assertConflict(() -> receipts.receive(id,shipment(request.reference(),a,1),"admin"));
        assertConflict(() -> receipts.receive(id,shipment("EXCESS-"+shortKey(),a,4),"admin"));
        assertEquals("PARTIAL", purchases.detail(id).order().status());
        assertEquals(2,purchases.detail(id).lines().getFirst().receivedQuantity());
        assertEquals(3,purchases.detail(id).lines().getFirst().remainingQuantity());
        assertConflict(() -> returns.post(id,returnRequest("RT-"+shortKey(),a,3),"admin"));
        returns.post(id,returnRequest("RT-"+shortKey(),a,1),"admin");
        assertEquals(1,purchases.detail(id).lines().getFirst().returnableQuantity());
        assertEquals(1,movements.balance(a,warehouse));
        purchases.receive(id,"admin");
        assertEquals("RECEIVED",purchases.detail(id).order().status());
        assertEquals(4,movements.balance(a,warehouse));
        assertEquals(2,movements.balance(b,warehouse));
        assertEquals(2,receipts.list(id,0,25).getTotalElements());
        assertTrue(receipts.list(id,0,25).getContent().stream().flatMap(r->r.lines().stream())
            .allMatch(r->r.movementId()!=null));
        assertEquals(partial.id(),receipts.receive(id,request,"admin").id());
        assertConflict(() -> purchases.receive(id,"admin"));
    }

    @Test
    void failedPartialReceiptRollsBackHeaderAndEarlierStockWork() {
        long a=addProduct(), b=addProduct();
        String warehouse="BLR-"+shortKey().toUpperCase(java.util.Locale.ROOT);
        long id=draft(warehouse,line(a,2),line(b,2)).order().id();
        purchases.order(id);
        var inactive=products.findById(b).orElseThrow();
        inactive.active=false;
        products.saveAndFlush(inactive);
        var request=new PurchaseReceiptService.Input("ROLLBACK-"+shortKey(),
            List.of(new PurchaseReceiptService.LineInput(a,1),new PurchaseReceiptService.LineInput(b,1)));
        assertConflict(() -> receipts.receive(id,request,"admin"));
        assertEquals(0,movements.balance(a,warehouse));
        assertEquals(0,receipts.list(id,0,25).getTotalElements());
        assertEquals("ORDERED",purchases.detail(id).order().status());
    }

    @Test
    void preMigrationFullReceiptAndReturnKeepTheirOriginalEntitlement() {
        long product=addProduct();
        String warehouse="BLR-"+shortKey().toUpperCase(java.util.Locale.ROOT);
        long id=draft(warehouse,line(product,3)).order().id();
        purchases.order(id);
        catalog.move(new CatalogService.StockInput(product,warehouse,3,CatalogService.Direction.IN,"PURCHASE:"+id),"admin");
        jdbc.update("update crm_purchase_order set status='RECEIVED', received_at=CURRENT_TIMESTAMP, received_by='admin' where id=?",id);
        var legacy=receipts.list(id,0,25).getContent().getFirst();
        assertTrue(legacy.legacy());
        assertNull(legacy.reference());
        assertEquals(3,legacy.lines().getFirst().quantity());
        assertEquals(3,purchases.detail(id).lines().getFirst().returnableQuantity());
        returns.post(id,returnRequest("LEGACY-"+shortKey(),product,1),"admin");
        assertEquals(2,purchases.detail(id).lines().getFirst().returnableQuantity());
        assertEquals(2,movements.balance(product,warehouse));
    }

    private static PurchaseReceiptService.Input shipment(String reference,long product,long quantity) {
        return new PurchaseReceiptService.Input(reference,List.of(new PurchaseReceiptService.LineInput(product,quantity)));
    }

    private static void assertConflict(org.junit.jupiter.api.function.Executable work) {
        assertEquals(HttpStatus.CONFLICT,assertThrows(ResponseStatusException.class,work).getStatusCode());
    }

    private PurchaseService.OrderDetail draft(String warehouse, PurchaseService.LineInput... lines) {
        var vendor = purchases.createVendor(new PurchaseService.VendorInput("VN-" + shortKey(), "Test supplier", null, null));
        return purchases.draft(new PurchaseService.OrderInput("PO-" + shortKey(), vendor.id(), warehouse, List.of(lines)), "admin");
    }

    private long addProduct() {
        return catalog.create(new CatalogService.ProductInput("SKU-" + shortKey(), "Test product", null, null, null, null,
            new BigDecimal("20.00"), new BigDecimal("9.00"), new BigDecimal("18.00"), 1, true, null)).id();
    }

    private PurchaseService.LineInput line(long id, int quantity) {
        return new PurchaseService.LineInput(id, quantity, new BigDecimal("10.00"));
    }

    private String shortKey() { return UUID.randomUUID().toString().substring(0, 8); }
}
