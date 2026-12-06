package com.crmnew.purchasing;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SupplierCashEvents extends JpaRepository<SupplierCashEvent,String> {}
interface SupplierDebitMatches extends JpaRepository<SupplierDebitMatch,String> {}
interface SupplierInvoices extends JpaRepository<SupplierInvoice,Long> {
    Optional<SupplierInvoice> findByVendorIdAndReference(long vendorId,String reference);
    Page<SupplierInvoice> findByOrderId(long orderId,Pageable page);
    @Query("select sum(i.taxableAmount) from SupplierInvoice i where i.orderId=:id")
    BigDecimal documentedTaxableAmount(@Param("id") long orderId);
}
