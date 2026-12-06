package com.crmnew.invoices;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface InvoiceLineRepository extends JpaRepository<InvoiceLine,Long> {
    boolean existsBySaleIdIn(Collection<Long> ids);
    List<InvoiceLine> findByInvoiceIdInOrderBySaleIdAsc(Collection<Long> ids);
}
