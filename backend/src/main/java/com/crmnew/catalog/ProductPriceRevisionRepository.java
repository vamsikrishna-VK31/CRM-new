package com.crmnew.catalog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

interface ProductPriceRevisionRepository extends Repository<ProductPriceRevision,Long> {
    ProductPriceRevision save(ProductPriceRevision revision);
    Page<ProductPriceRevision> findByProductId(long productId, Pageable pageable);
}
