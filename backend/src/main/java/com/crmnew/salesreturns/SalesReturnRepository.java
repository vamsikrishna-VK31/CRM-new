package com.crmnew.salesreturns;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.util.Optional;

public interface SalesReturnRepository extends JpaRepository<SalesReturn,Long> {
    Optional<SalesReturn> findByReference(String reference);
    interface Totals {
        Long getQuantity();
        BigDecimal getSubtotal();
        BigDecimal getTax();
        BigDecimal getTotal();
        BigDecimal getProductCost();
    }
    @Query("""
        select coalesce(sum(r.quantity),0) as quantity, coalesce(sum(r.subtotal),0) as subtotal,
            coalesce(sum(r.tax),0) as tax, coalesce(sum(r.total),0) as total, coalesce(sum(r.productCost),0) as productCost
        from SalesReturn r where r.saleId=:saleId
        """)
    Totals totalsBySale(@Param("saleId") long saleId);
}
