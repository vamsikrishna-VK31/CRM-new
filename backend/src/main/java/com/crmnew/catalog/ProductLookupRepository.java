package com.crmnew.catalog;

import java.util.List;
import org.springframework.data.repository.Repository;

public interface ProductLookupRepository extends Repository<Product, Long> {
    // SKU and barcode are each unique; combined exact matches can contain at most two products.
    List<Product> findBySkuOrBarcode(String sku, String barcode);
}
