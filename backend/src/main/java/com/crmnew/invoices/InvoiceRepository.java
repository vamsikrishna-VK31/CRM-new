package com.crmnew.invoices;

import java.time.LocalDate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    String FILTER = """
        from Invoice i
        where (:pattern = '' or lower(i.number) like :pattern escape '!'
            or lower(i.saleReference) like :pattern escape '!'
            or lower(i.buyerName) like :pattern escape '!')
          and (:overdue = false or i.dueDate < :today)
          and (:outstanding = false or exists (
            select l.id from InvoiceLine l join Sale s on s.id=l.saleId
            where l.invoiceId=i.id and l.total>s.paid+s.credited
          ) or (i.lineCount=1 and exists (
            select s.id from Sale s where s.id=i.saleId and i.total>s.paid+s.credited
          )))
        """;

    @Query(value = "select i " + FILTER, countQuery = "select count(i.id) " + FILTER)
    Page<Invoice> filter(String pattern, boolean outstanding, boolean overdue, LocalDate today, Pageable page);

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
