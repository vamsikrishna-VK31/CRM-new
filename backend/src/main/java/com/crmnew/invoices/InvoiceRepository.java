package com.crmnew.invoices;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    boolean existsBySaleId(Long saleId);

    @Query("select count(i) from Invoice i join Sale s on s.id=i.saleId where i.total > s.paid + s.credited")
    long countOutstanding();
}
