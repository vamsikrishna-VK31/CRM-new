package com.crmnew.catalog;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/products")
public class ProductLookupController {
    public record Match(long id, String name, String sku, String barcode, String category, String brand,
                        BigDecimal unitPrice, long stockQuantity, String stockStatus, boolean active,
                        Product.TrackingMode trackingMode, List<String> matchedOn) {}
    public record Results(List<Match> matches) {}

    private final ProductLookupRepository records;
    private final CatalogService catalog;

    public ProductLookupController(ProductLookupRepository records, CatalogService catalog) {
        this.records = records;
        this.catalog = catalog;
    }

    @GetMapping("/lookup")
    @Transactional(readOnly = true)
    public ResponseEntity<Results> lookup(@RequestParam String code) {
        String key = code.strip();
        if (key.isBlank() || key.length() > 80 || key.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter an exact SKU or barcode of up to 80 characters");
        }
        var matches = records.findBySkuOrBarcode(key, key).stream()
            .sorted(Comparator.comparing((Product p) -> !key.equals(p.sku)).thenComparing(p -> p.id))
            .map(row -> {
                var detail = catalog.detail(row.id);
                var matchedOn = new ArrayList<String>(2);
                if (key.equals(detail.sku())) matchedOn.add("SKU");
                if (key.equals(detail.barcode())) matchedOn.add("BARCODE");
                return new Match(detail.id(), detail.name(), detail.sku(), detail.barcode(), detail.category(),
                    detail.brand(), detail.unitPrice(), detail.stockQuantity(), detail.stockStatus(),
                    detail.active(), detail.trackingMode(), List.copyOf(matchedOn));
            }).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Results(matches));
    }
}
