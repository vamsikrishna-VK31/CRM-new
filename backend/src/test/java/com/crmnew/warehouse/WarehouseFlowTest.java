package com.crmnew.warehouse;

import com.crmnew.catalog.CatalogService;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static com.crmnew.catalog.CatalogService.Direction.IN;
import static com.crmnew.catalog.CatalogService.Direction.OUT;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:warehouse-flow;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.admin-password=integration-password",
    "crm.jwt-secret=integration-key-not-used-in-production"
})
@AutoConfigureMockMvc
class WarehouseFlowTest {
    @Autowired WarehouseService warehouses;
    @Autowired MockMvc mvc;
    @Autowired CatalogService catalog;

    @Test
    void anonymousCannotReadStockLocations() throws Exception {
        mvc.perform(get("/api/warehouses")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/warehouses/balances").param("code", "BLR")).andExpect(status().isUnauthorized());
    }

    @Test
    void registeringLegacyLocationKeepsTheSameMovementDerivedBalances() {
        String code = "LEGACY-" + unique();
        long id = addProduct();
        long zero = addProduct();
        catalog.move(new CatalogService.StockInput(id, code, 8, IN, "Opening stock"), "admin");
        catalog.move(new CatalogService.StockInput(id, code, 2, OUT, "Warehouse issue"), "admin");
        catalog.move(new CatalogService.StockInput(zero, code, 2, IN, "Temporary stock"), "admin");
        catalog.move(new CatalogService.StockInput(zero, code, 2, OUT, "Stock fully used"), "admin");
        assertTrue(warehouses.unregistered(0, 100).getContent().contains(code));
        var legacy = warehouses.balances(code, 0, 1);
        assertFalse(legacy.registered());
        assertEquals(1, legacy.stock().getTotalElements());
        var row = legacy.stock().getContent().getFirst();
        assertEquals(id, row.productId());
        assertEquals(6, row.quantity());
        assertEquals(new BigDecimal("48.00"), row.valuation());

        var registered = warehouses.create(new WarehouseService.WarehouseInput(code.toLowerCase(), "Main warehouse", "Bengaluru",
            "Site manager", "site@example.com", true, null));
        assertEquals(code, registered.code());
        assertFalse(warehouses.unregistered(0, 100).getContent().contains(code));
        var persisted = warehouses.balances(code, 0, 25);
        assertTrue(persisted.registered());
        assertEquals(legacy.stock().getContent(), persisted.stock().getContent());
    }

    @Test
    void editsContactAndStatusWithVersionWithoutMakingDirectoryMandatory() {
        String code = "EMPTY-" + unique();
        var created = warehouses.create(new WarehouseService.WarehouseInput(code, "Storage", "Pune", null, null, true, null));

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> warehouses.create(
            new WarehouseService.WarehouseInput(code.toLowerCase(), "Duplicate", "Pune", null, null, true, null))).getStatusCode());
        assertTrue(warehouses.balances(code, 0, 25).stock().getContent().isEmpty());

        var updated = warehouses.update(new WarehouseService.WarehouseInput(code, "Storage", "Mumbai", "Operations team",
            "ops@example.com", false, created.version()));
        assertFalse(updated.active());
        assertTrue(warehouses.list("inactive", 0, 100).getContent().contains(updated));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> warehouses.update(
            new WarehouseService.WarehouseInput(code, "Stale rename", "Pune", null, null, true, created.version()))).getStatusCode());
    }

    @Test
    void transferAppearsAsOneDeductionAndOneIncreaseAcrossLocations() {
        String from = "ORIGIN-" + unique();
        String to = "DESTINATION-" + unique();
        long id = addProduct();
        catalog.move(new CatalogService.StockInput(id, from, 9, IN, "Opening stock"), "admin");
        catalog.transfer(new CatalogService.TransferInput(id, from, to, 4, "Transfer"), "admin");
        assertEquals(5, warehouses.balances(from, 0, 25).stock().getContent().getFirst().quantity());
        assertEquals(4, warehouses.balances(to, 0, 25).stock().getContent().getFirst().quantity());
    }

    private long addProduct() {
        return catalog.create(new CatalogService.ProductInput("SKU-" + unique(), "Stock item", null, null, null, null,
            new BigDecimal("20.00"), new BigDecimal("8.00"), new BigDecimal("18.00"), 1, true, null)).id();
    }

    private String unique() { return UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT); }
}
