package com.crmnew.purchasing;

import com.crmnew.catalog.CatalogService;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.catalog.StockMovementRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
    @Autowired SupplierSettlementService settlements;
    @Autowired SupplierDocumentsService documents;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired CatalogService catalog;
    @Autowired StockMovementRepository movements;
    @Autowired ProductRepository products;
    @Autowired MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;

    @Test
    void anonymousUsersCannotReadVendorOrPurchaseData() throws Exception {
        mvc.perform(get("/api/vendors")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/purchases")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/supplier-settlements")).andExpect(status().isUnauthorized());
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
        assertEquals(new BigDecimal("30.00"), settlements.get(id, 0, 25).receivedCost());
        assertNull(legacy.reference());
        assertEquals(3,legacy.lines().getFirst().quantity());
        assertEquals(3,purchases.detail(id).lines().getFirst().returnableQuantity());
        returns.post(id,returnRequest("LEGACY-"+shortKey(),product,1),"admin");
        assertEquals(2,purchases.detail(id).lines().getFirst().returnableQuantity());
        assertEquals(2,movements.balance(product,warehouse));
    }

    @Test
    void settlementPaysOnlyForReceivedGoodsAndRefundsOnlyCreditFromLinkedReturns() {
        long product = addProduct();
        long id = draft("BLR-" + shortKey(), line(product, 5)).order().id();
        purchases.order(id);
        String paymentRef = "PAY-" + shortKey();
        var payment = new SupplierSettlementService.Input(paymentRef, SupplierSettlementService.Type.PAYMENT, new BigDecimal("30.00"));
        assertConflict(() -> settlements.record(id, payment, "admin"));
        receipts.receive(id, shipment("BOX-" + shortKey(), product, 3), "admin");
        var recorded = settlements.record(id, payment, "admin");
        assertEquals(new BigDecimal("30.00"), recorded.receivedCost());
        assertEquals(new BigDecimal("0.00"), recorded.outstandingAmount());
        assertEquals(recorded, settlements.record(id, payment, "different-actor"));
        assertConflict(() -> settlements.record(id,
            new SupplierSettlementService.Input(paymentRef, SupplierSettlementService.Type.PAYMENT, new BigDecimal("29.00")), "admin"));
        long otherId = draft("BLR-" + shortKey(), line(product, 5)).order().id();
        assertConflict(() -> settlements.record(otherId, payment, "admin"));
        returns.post(id, returnRequest("RT-" + shortKey(), product, 2), "admin");
        var credit = settlements.get(id, 0, 25);
        assertEquals(new BigDecimal("20.00"), credit.returnedCost());
        assertEquals(new BigDecimal("10.00"), credit.netGoodsCost());
        assertEquals(new BigDecimal("20.00"), credit.supplierCredit());
        assertConflict(() -> settlements.record(id, settlementInput(SupplierSettlementService.Type.REFUND, "20.01"), "admin"));
        var refunded = settlements.record(id, settlementInput(SupplierSettlementService.Type.REFUND, "15.00"), "admin");
        assertEquals(new BigDecimal("15.00"), refunded.refundedAmount());
        assertEquals(2, refunded.totalEntries());
        assertEquals(new BigDecimal("5.00"), refunded.supplierCredit());

        purchases.receive(id, "admin");
        assertEquals(new BigDecimal("15.00"), settlements.get(id, 0, 1).outstandingAmount());
        var older = settlements.get(id, 1, 1);
        assertEquals(2, older.totalEntries());
        assertEquals(paymentRef.toUpperCase(java.util.Locale.ROOT), older.entries().getFirst().reference());
        assertTrue(settlements.orders(0, 100).getContent().stream().anyMatch(it -> it.orderId() == id && "Test supplier".equals(it.vendor())));
        assertFalse(settlements.orders(0, 100).getContent().stream().anyMatch(it -> it.orderId() == otherId));
    }

    @Test
    void concurrentSupplierPaymentAttemptsCannotOverpay() throws Exception {
        long id = draft("BLR-" + shortKey(), line(addProduct(), 5)).order().id();
        purchases.order(id);
        purchases.receive(id, "admin");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            java.util.concurrent.Callable<HttpStatus> pay = () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Payment start not signalled");
                try {
                    settlements.record(id, settlementInput(SupplierSettlementService.Type.PAYMENT, "35.00"), "admin");
                    return HttpStatus.OK;
                } catch (ResponseStatusException ex) {
                    return HttpStatus.valueOf(ex.getStatusCode().value());
                }
            };
            var first = pool.submit(pay);
            var second = pool.submit(pay);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(java.util.Set.of(HttpStatus.OK, HttpStatus.CONFLICT),
                java.util.Set.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)));
        }
        var saved = settlements.get(id, 0, 25);
        assertEquals(1, saved.totalEntries());
        assertEquals(new BigDecimal("15.00"), saved.outstandingAmount());
    }

    @Test
    void accountantCanRecordSettlementWithoutPurchasingWriteAccessAndManagerCanOnlyRead() throws Exception {
        long id = draft("BLR-" + shortKey(), line(addProduct(), 5)).order().id();
        purchases.order(id);
        purchases.receive(id, "admin");
        String admin = bearer("admin", "integration-password");
        String accountant = registerRole(admin, "ACCOUNTANT");
        String manager = registerRole(admin, "MANAGER");
        String inventory = registerRole(admin, "INVENTORY_MANAGER");
        String path = "/api/supplier-settlements/" + id;
        String request = mapper.writeValueAsString(settlementInput(SupplierSettlementService.Type.PAYMENT, "10.00"));
        mvc.perform(get("/api/supplier-settlements").header("Authorization", accountant)).andExpect(status().isOk());
        mvc.perform(post(path).contentType("application/json").content(request).header("Authorization", accountant))
            .andExpect(status().isOk()).andExpect(jsonPath("$.paidAmount").value(10));
        mvc.perform(post("/api/purchases/" + id + "/receive").header("Authorization", accountant)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", manager)).andExpect(status().isOk());
        mvc.perform(post(path).contentType("application/json").content(request).header("Authorization", manager))
            .andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", inventory)).andExpect(status().isForbidden());
    }

    @Test
    void supplierInvoiceRecordsDocumentTaxAndWithholdingWithoutEditingGoodsOrCash() {
        long product=addProduct();
        long vendor=vendor();
        long order=received(vendor,product,5);
        String ref="INV-"+shortKey();
        var date=LocalDate.now(ZoneId.of("Asia/Kolkata"));
        var draft=new SupplierDocumentsService.InvoiceInput(ref,date,new BigDecimal("40"),new BigDecimal("7.20"),new BigDecimal("2.20"));
        var original=settlements.get(order,0,25);
        var saved=documents.invoice(order,draft,"accountant");
        assertEquals(new BigDecimal("47.20"),saved.invoiceTotal());
        assertEquals(new BigDecimal("45.00"),saved.statedNetAfterWithholding());
        assertEquals(saved,documents.invoice(order,draft,"retry"));
        assertEquals(original,settlements.get(order,0,25));
        assertEquals(List.of(saved),documents.invoices(order,0,25).getContent());
        long other=received(vendor,product,8);
        assertConflict(()->documents.invoice(other,draft,"accountant"));
        assertConflict(()->documents.invoice(order,new SupplierDocumentsService.InvoiceInput("OVER-"+shortKey(),date,
            new BigDecimal("10.01"),BigDecimal.ZERO,BigDecimal.ZERO),"accountant"));
        assertEquals(HttpStatus.BAD_REQUEST,assertThrows(ResponseStatusException.class,()->documents.invoice(order,
            new SupplierDocumentsService.InvoiceInput("FUTURE-"+shortKey(),date.plusDays(1),BigDecimal.ONE,BigDecimal.ZERO,BigDecimal.ZERO),
            "accountant")).getStatusCode());
    }

    @Test
    void sameSupplierBatchUsesOneExternalPaymentAndDebitsMatchAtMostOnce() {
        long product=addProduct();
        long vendor=vendor();
        long first=received(vendor,product,4);
        long second=received(vendor,product,3);
        long foreign=received(vendor(),product,3);
        String ref="BATCH-"+shortKey();
        var a=new SupplierSettlementService.BatchAllocation(first,new BigDecimal("35"));
        var b=new SupplierSettlementService.BatchAllocation(second,new BigDecimal("25"));
        var outside=new SupplierSettlementService.BatchAllocation(foreign,new BigDecimal("25"));
        var batch=new SupplierSettlementService.BatchInput(ref,new BigDecimal("60"),List.of(a,b));
        assertConflict(()->settlements.recordBatch(new SupplierSettlementService.BatchInput(ref,new BigDecimal("60"),List.of(a,outside)),"accountant"));
        var tooBig=new SupplierSettlementService.BatchAllocation(second,new BigDecimal("31"));
        assertConflict(()->settlements.recordBatch(new SupplierSettlementService.BatchInput(ref,new BigDecimal("66"),List.of(a,tooBig)),"accountant"));
        assertEquals(BigDecimal.ZERO.setScale(2),settlements.get(first,0,25).paidAmount());
        var captured=settlements.recordBatch(batch,"accountant");
        assertEquals(captured,settlements.recordBatch(new SupplierSettlementService.BatchInput(ref.toUpperCase(),new BigDecimal("60.00"),List.of(b,a)),"retry"));
        assertEquals(captured,settlements.batch(ref));
        var replacedA=new SupplierSettlementService.BatchAllocation(first,new BigDecimal("34"));
        var replacedB=new SupplierSettlementService.BatchAllocation(second,new BigDecimal("26"));
        assertConflict(()->settlements.recordBatch(new SupplierSettlementService.BatchInput(ref,new BigDecimal("60"),List.of(replacedA,replacedB)),"accountant"));
        assertConflict(()->settlements.record(first,new SupplierSettlementService.Input(ref,SupplierSettlementService.Type.PAYMENT,BigDecimal.ONE),"accountant"));
        var retained=settlements.get(first,0,25);
        var split=retained.entries().getFirst();
        assertTrue(split.partOfBatch());
        assertEquals(ref.toUpperCase(java.util.Locale.ROOT),split.reference());
        assertEquals(new BigDecimal("5.00"),retained.outstandingAmount());
        assertEquals(new BigDecimal("25.00"),settlements.get(second,0,25).paidAmount());

        var date=LocalDate.now(ZoneId.of("Asia/Kolkata"));
        var debit=new SupplierDocumentsService.DebitInput(ref,"OPERATING","DEBIT-"+shortKey(),date,new BigDecimal("60"));
        assertConflict(()->documents.match(new SupplierDocumentsService.DebitInput(ref,debit.accountAlias(),debit.bankReference(),date,
            new BigDecimal("55")),"accountant"));
        var linked=documents.match(debit,"accountant");
        assertEquals(linked,documents.match(debit,"retry"));
        assertConflict(()->documents.match(new SupplierDocumentsService.DebitInput(ref,"SECONDARY",debit.bankReference(),date,
            new BigDecimal("60")),"accountant"));
        String otherRef="SINGLE-"+shortKey();
        settlements.record(second,new SupplierSettlementService.Input(otherRef,SupplierSettlementService.Type.PAYMENT,new BigDecimal("5")),
            "accountant");
        assertConflict(()->documents.match(new SupplierDocumentsService.DebitInput(otherRef,debit.accountAlias(),debit.bankReference(),date,
            new BigDecimal("5")),"accountant"));
        assertEquals(retained,settlements.get(first,0,25));
        assertTrue(documents.debitMatches(0,100).getContent().contains(linked));
    }

    @Test
    void oneExternalReferenceCannotRaceIntoDisjointSingleAndBatchPayments() throws Exception {
        long vendor=vendor(), product=addProduct();
        long first=received(vendor,product,4), second=received(vendor,product,4);
        long third=received(vendor,product,4);
        String reference="RACE-"+shortKey();
        var amount=new BigDecimal("20.00");
        var single=new SupplierSettlementService.Input(reference,SupplierSettlementService.Type.PAYMENT,amount);
        var batch=new SupplierSettlementService.BatchInput(reference,amount,List.of(
            new SupplierSettlementService.BatchAllocation(first,BigDecimal.TEN),
            new SupplierSettlementService.BatchAllocation(second,BigDecimal.TEN)));
        var start=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{
                if(!start.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Payment start not signalled");
                try { settlements.record(third,single,"single");return HttpStatus.OK; }
                catch(ResponseStatusException e){return HttpStatus.valueOf(e.getStatusCode().value());}
            });
            var b=pool.submit(()->{
                if(!start.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Payment start not signalled");
                try { settlements.recordBatch(batch,"batch");return HttpStatus.OK; }
                catch(ResponseStatusException e){return HttpStatus.valueOf(e.getStatusCode().value());}
            });
            start.countDown();
            assertEquals(java.util.Set.of(HttpStatus.OK,HttpStatus.CONFLICT),
                java.util.Set.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS)));
        }
        assertEquals(amount,settlements.get(first,0,25).paidAmount().add(settlements.get(second,0,25).paidAmount())
             .add(settlements.get(third,0,25).paidAmount()));
    }

    @Test
    void supplierFinancialWritesRequireExistingFinanceRole() throws Exception {
        long vendor=vendor(), product=addProduct();
        long first=received(vendor,product,4), second=received(vendor,product,4);
        String base="/api/supplier-settlements";
        String admin=bearer("admin","integration-password");
        String accountant=registerRole(admin,"ACCOUNTANT"), manager=registerRole(admin,"MANAGER");
        String ref="HTTP-BATCH-"+shortKey();
        String batch=mapper.writeValueAsString(new SupplierSettlementService.BatchInput(ref,new BigDecimal("16"),List.of(
            new SupplierSettlementService.BatchAllocation(first,new BigDecimal("9")),
            new SupplierSettlementService.BatchAllocation(second,new BigDecimal("7")))));
        mvc.perform(post(base+"/batches").contentType("application/json").content(batch).header("Authorization",manager))
            .andExpect(status().isForbidden());
        mvc.perform(post(base+"/batches").contentType("application/json").content(batch).header("Authorization",accountant))
            .andExpect(status().isOk()).andExpect(jsonPath("$.allocations.length()").value(2));
        mvc.perform(get(base+"/batches").param("reference",ref).header("Authorization",manager))
            .andExpect(status().isOk()).andExpect(jsonPath("$.amount").value("16.00"));
        mvc.perform(get(base+"/debit-matches").header("Authorization",manager)).andExpect(status().isOk());
        var date=LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String invoice=mapper.writeValueAsString(new SupplierDocumentsService.InvoiceInput("HTTP-INVOICE-"+shortKey(),date,
            BigDecimal.TEN,BigDecimal.ONE,BigDecimal.ZERO));
        mvc.perform(post(base+"/"+first+"/supplier-invoices").contentType("application/json").content(invoice).header("Authorization",manager))
            .andExpect(status().isForbidden());
        mvc.perform(post(base+"/"+first+"/supplier-invoices").contentType("application/json").content(invoice).header("Authorization",accountant))
            .andExpect(status().isOk()).andExpect(jsonPath("$.invoiceTotal").value("11.00"));
    }

    private long vendor() {
        return purchases.createVendor(new PurchaseService.VendorInput("VN-"+shortKey(),"Batch invoice supplier",null,null)).id();
    }

    private long received(long vendor,long product,int quantity) {
        var order = purchases.draft(new PurchaseService.OrderInput("PO-"+shortKey(),vendor,"BLR-"+shortKey(),
            List.of(line(product,quantity))),"admin");
        long id=order.order().id(); purchases.order(id); purchases.receive(id,"admin"); return id;
    }

    private String registerRole(String admin, String role) throws Exception {
        String username = "settlement-" + shortKey();
        String password = "SettlementIntegrationPassword";
        String input = mapper.writeValueAsString(java.util.Map.of("username", username, "password", password, "role", role));
        mvc.perform(post("/api/admin/accounts").contentType("application/json").content(input).header("Authorization", admin))
            .andExpect(status().isCreated());
        return bearer(username, password);
    }

    private String bearer(String username, String password) throws Exception {
        String input = mapper.writeValueAsString(java.util.Map.of("username", username, "password", password));
        var response = mvc.perform(post("/api/auth/login").contentType("application/json").content(input))
            .andExpect(status().isOk()).andReturn();
        return "Bearer " + mapper.readTree(response.getResponse().getContentAsByteArray()).get("token").asText();
    }

    private SupplierSettlementService.Input settlementInput(SupplierSettlementService.Type type, String amount) {
        return new SupplierSettlementService.Input("CASH-" + shortKey(), type, new BigDecimal(amount));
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
