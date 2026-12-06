package com.crmnew.catalog;

import java.math.BigDecimal;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ProductLookupControllerTest {
    private String queriedCode;
    private int queries;
    private int detailCalls;
    private List<Product> repositoryRows = List.of();
    private final Map<Long, CatalogService.ProductView> details = new HashMap<>();
    private final ProductLookupRepository repository = (sku, barcode) -> {
        assertEquals(sku, barcode);
        queriedCode = sku;
        queries++;
        return repositoryRows;
    };
    private final CatalogService catalog = new CatalogService(null, null, null) {
        @Override public ProductView detail(long id) {
            detailCalls++;
            return details.get(id);
        }
    };
    private final ProductLookupController controller = new ProductLookupController(repository, catalog);

    @Test void orderedExactMatchPreservesLeadingZeroAndDisambiguatesCrossFieldCollisions() {
        var byBarcode = row(9L, "OTHER", "00123");
        var bySku = row(8L, "00123", null);
        repositoryRows = List.of(byBarcode, bySku);
        details.put(9L, detail(byBarcode, 4));
        details.put(8L, detail(bySku, 6));

        var result = controller.lookup("  00123  ");
        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertEquals("00123", queriedCode);
        assertEquals(2, detailCalls);
        assertTrue(result.getHeaders().getCacheControl().contains("no-store"));
        var matches = result.getBody().matches();
        assertEquals(List.of(8L,9L), matches.stream().map(ProductLookupController.Match::id).toList());
        assertEquals(List.of("SKU"), matches.get(0).matchedOn());
        assertEquals(List.of("BARCODE"), matches.get(1).matchedOn());
        assertEquals(4, matches.get(1).stockQuantity());
    }

    @Test void rejectsBlankAndEmbeddedControlsBeforeQuerying() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, ()->controller.lookup(" ")).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, ()->controller.lookup("12\u000034")).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, ()->controller.lookup("x".repeat(81))).getStatusCode());
        assertEquals(0, queries);
        assertEquals(0, detailCalls);
    }

    @Test void anUnknownExactCodeReturnsAnEmptyArray() {
        assertTrue(controller.lookup("unknown").getBody().matches().isEmpty());
        assertEquals("unknown", queriedCode);
        assertEquals(1, queries);
        assertEquals(0, detailCalls);
    }

    private Product row(Long id, String sku, String barcode) {
        var product = new Product();
        product.id = id; product.sku = sku; product.barcode = barcode;
        return product;
    }

    private CatalogService.ProductView detail(Product p, long balance) {
        return new CatalogService.ProductView(p.id,0L,p.sku,"Fixture "+p.id,p.barcode,"Hardware","Test",null,
            BigDecimal.TEN,BigDecimal.ONE,BigDecimal.ZERO,1,true,balance,"IN_STOCK",Product.TrackingMode.NONE);
    }
}
