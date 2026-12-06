package com.crmnew.dashboard;

import com.crmnew.catalog.Product;
import com.crmnew.catalog.StockMovement;
import com.crmnew.contacts.Contact;
import com.crmnew.expenses.Expense;
import com.crmnew.sales.Payment;
import com.crmnew.sales.Sale;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Repository
public class DashboardQueries {
    private final EntityManager entityManager;

    public DashboardQueries(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    List<Sale> salesBetween(Instant start, Instant end) {
        return entityManager.createQuery("""
                select s from Sale s where s.postedAt >= :start and s.postedAt < :end
                """, Sale.class).setParameter("start", start).setParameter("end", end).getResultList();
    }

    record Credit(long productId, String reference, long quantity, BigDecimal subtotal, BigDecimal productCost, Instant at) {}
    List<Credit> creditsBetween(Instant start, Instant end) {
        return entityManager.createQuery("""
                select r.productId,r.reference,r.quantity,r.subtotal,r.productCost,r.recordedAt
                from SalesReturn r where r.recordedAt >= :start and r.recordedAt < :end
                """, Object[].class).setParameter("start",start).setParameter("end",end).getResultList().stream()
                .map(r->new Credit(((Number)r[0]).longValue(),(String)r[1],((Number)r[2]).longValue(),
                        (BigDecimal)r[3],(BigDecimal)r[4],(Instant)r[5])).toList();
    }

    List<Payment> receiptsBetween(Instant start, Instant end) {
        return entityManager.createQuery("""
                select p from Payment p where p.recordedAt >= :start and p.recordedAt < :end
                """, Payment.class).setParameter("start", start).setParameter("end", end).getResultList();
    }

    List<Expense> expensesBetween(LocalDate start, LocalDate end) {
        return entityManager.createQuery("""
                select e from Expense e where e.expenseDate >= :start and e.expenseDate < :end
                """, Expense.class).setParameter("start", start).setParameter("end", end).getResultList();
    }

    List<StockMovement> movesBetween(Instant start, Instant end) {
        return entityManager.createQuery("""
                select m from StockMovement m where m.recordedAt >= :start and m.recordedAt < :end
                """, StockMovement.class).setParameter("start", start).setParameter("end", end).getResultList();
    }

    record StageTotal(Contact.Stage stage, long count) {}
    List<StageTotal> leadFunnel() {
        return entityManager.createQuery("""
                select c.stage, count(c) from Contact c where c.kind = :type group by c.stage
                """, Object[].class).setParameter("type", Contact.Kind.LEAD).getResultList().stream()
                .map(r -> new StageTotal((Contact.Stage) r[0], ((Number) r[1]).longValue())).toList();
    }

    record ProductStock(long productId, String name, String sku, BigDecimal unitCost, long quantity, long reorderLevel, boolean active) {}
    List<ProductStock> productStock() {
        return entityManager.createQuery("""
                select p.id,p.name,p.sku,p.unitCost,coalesce(sum(m.quantity),0),p.reorderLevel,p.active
                from Product p left join StockMovement m on m.productId = p.id
                group by p.id,p.name,p.sku,p.unitCost,p.reorderLevel,p.active
                """, Object[].class).getResultList().stream()
                .map(r -> new ProductStock(((Number) r[0]).longValue(), (String) r[1], (String) r[2], (BigDecimal) r[3],
                        ((Number) r[4]).longValue(), ((Number) r[5]).longValue(), (Boolean) r[6])).toList();
    }

    record CustomerDateCoverage(Instant firstKnown, long undated) {}
    record CustomerDateCount(LocalDate date, long count) {}
    CustomerDateCoverage customerDateCoverage(Instant end) {
        var row=entityManager.createQuery("""
                select min(c.createdAt),sum(case when c.createdAt is null then 1 else 0 end)
                from Contact c where c.kind=:kind and (c.createdAt is null or c.createdAt<:end)
                """,Object[].class).setParameter("kind",Contact.Kind.CUSTOMER).setParameter("end",end)
            .setHint("jakarta.persistence.query.timeout",2500).getSingleResult();
        return new CustomerDateCoverage((Instant)row[0],row[1]==null?0:((Number)row[1]).longValue());
    }
    List<CustomerDateCount> knownNewCustomers(Instant start,Instant end) {
        var day="cast(floor((extract(epoch from c.created_at)+19800)/86400.0) as bigint)";
        var query=entityManager.createNativeQuery("select "+day+",count(*) from crm_contact c "+
                "where kind='CUSTOMER' and c.created_at>=:start and c.created_at<:end group by "+day)
            .setParameter("start",start).setParameter("end",end).setHint("jakarta.persistence.query.timeout",2500);
        @SuppressWarnings("unchecked") List<Object[]> rows=query.getResultList();
        return rows.stream().map(r->new CustomerDateCount(LocalDate.ofEpochDay(((Number)r[0]).longValue()),
                ((Number)r[1]).longValue())).toList();
    }

    record CustomerBalance(long customerId, BigDecimal amount) {}
    List<CustomerBalance> debtors() {
        return entityManager.createQuery("""
                select s.customerId,sum(s.total-s.paid-s.credited) from Sale s where s.total>s.paid+s.credited
                group by s.customerId order by sum(s.total-s.paid-s.credited) desc,s.customerId asc
                """, Object[].class).setMaxResults(8).getResultList().stream()
                .map(r -> new CustomerBalance(((Number) r[0]).longValue(), (BigDecimal) r[1])).toList();
    }

    List<Contact> contacts(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return entityManager.createQuery("select c from Contact c where c.id in :ids", Contact.class)
                .setParameter("ids", ids).getResultList();
    }

    List<Product> products(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return entityManager.createQuery("select p from Product p where p.id in :ids", Product.class)
                .setParameter("ids", ids).getResultList();
    }
}
