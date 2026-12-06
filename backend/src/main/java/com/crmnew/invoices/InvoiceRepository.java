package com.crmnew.invoices;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    boolean existsBySaleIdIn(java.util.Collection<Long> ids);

    @Query("""
        select count(distinct i.id) from Invoice i
         left join InvoiceLine l on l.invoiceId=i.id
         join Sale s on s.id=coalesce(l.saleId,i.saleId)
        where coalesce(l.total,i.total)>s.paid+s.credited
          and (l.saleId is not null or i.lineCount=1)
        """)
    long countOutstanding();
}
