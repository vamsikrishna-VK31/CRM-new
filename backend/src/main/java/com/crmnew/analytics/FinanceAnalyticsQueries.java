package com.crmnew.analytics;

import jakarta.persistence.EntityManager;
import java.math.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.stereotype.Repository;

/** Ledger projections. Materializes aggregate rows only; scope is bounded by the overview windows. */
@Repository
class FinanceAnalyticsQueries {
    // Current Indian business dates are IST (UTC+05:30) and have no daylight saving.
    private static final String IST_DAY="cast(floor((extract(epoch from %s)+19800)/86400.0) as bigint)";
    private static final String ENTRIES="""
        with entries(customer_id,product_id,occurred_at,revenue,cost,posted) as (
            select s.customer_id,s.product_id,s.posted_at,s.subtotal,s.unit_cost*s.quantity,1
            from crm_sale s
            where s.posted_at >= :start and s.posted_at < :end
            union all
            select s.customer_id,r.product_id,r.recorded_at,-r.subtotal,-r.product_cost,0
            from crm_sales_return r join crm_sale s on s.id=r.sale_id
            where r.recorded_at >= :start and r.recorded_at < :end
        )
        """;
    private static final int DIMENSION_LIMIT=12;
    private final EntityManager db;
    FinanceAnalyticsQueries(EntityManager db){this.db=db;}

    record SalesDay(LocalDate date,BigDecimal revenue,BigDecimal cost,long postedSales) {}
    record AmountDay(LocalDate date,BigDecimal amount) {}
    record Aggregate(long id,String label,String code,BigDecimal revenue,BigDecimal cost) {}
    record CategoryAggregate(String category,BigDecimal revenue,BigDecimal cost) {}
    record CollectionsCohort(long count,BigDecimal collectible,BigDecimal receipts) {}
    record CashDay(LocalDate date,BigDecimal supplierPayments,BigDecimal supplierRefunds) {}
    record InventoryDemand(String sku,String name,long sellable,long week1,long week2,long week3,long week4) {}
    record ValuationPair(BigDecimal opening,BigDecimal closing) {}

    List<SalesDay> salesDays(Instant start,Instant end) {
        String day=IST_DAY.formatted("e.occurred_at");
        return query(ENTRIES+"select "+day+" as day_key,sum(e.revenue),sum(e.cost),sum(e.posted) from entries e group by "+day,
            start,end,0,r->new SalesDay(calendarDay(r[0]),money(r[1]),money(r[2]),((Number)r[3]).longValue()));
    }
    List<AmountDay> receiptDays(Instant start,Instant end) {
        String day=IST_DAY.formatted("p.recorded_at");
        return query("select "+day+" as day_key,sum(p.amount) from crm_sale_payment p where p.recorded_at >= :start and p.recorded_at < :end group by "+day,
            start,end,0,r->new AmountDay(calendarDay(r[0]),money(r[1])));
    }
    List<AmountDay> expenseDays(LocalDate start,LocalDate end) {
        return db.createQuery("""
                select e.expenseDate,sum(e.amount) from Expense e
                where e.expenseDate >= :start and e.expenseDate < :end group by e.expenseDate
                """,Object[].class).setParameter("start",start).setParameter("end",end)
            .setHint("jakarta.persistence.query.timeout",2500).getResultList().stream()
            .map(r->new AmountDay((LocalDate)r[0],money(r[1]))).toList();
    }
    List<CashDay> supplierCashDays(Instant start,Instant end){
        // Legacy and individual entries use the settlement ledger. Batch headers own all batch money;
        // their in-order allocation rows would otherwise count the same disbursement twice.
        String day=IST_DAY.formatted("c.recorded_at");
        return query("""
            with cash_events(recorded_at,kind,amount) as (
                select recorded_at,cast(type as varchar(16)),amount from crm_supplier_settlement
                where batch_reference is null and recorded_at>=:start and recorded_at<:end
                union all
                select recorded_at,cast(kind as varchar(16)),amount from crm_supplier_cash_event
                where kind='BATCH' and recorded_at>=:start and recorded_at<:end
            )
            select """+" "+day+",sum(case when c.kind in ('PAYMENT','BATCH') then amount else 0 end),"+
            "sum(case when c.kind='REFUND' then amount else 0 end) from cash_events c group by "+day,
            start,end,0,r->new CashDay(calendarDay(r[0]),money(r[1]),money(r[2])));
    }
    List<AmountDay> disbursementDays(LocalDate start,LocalDate end) {
        return localCashDays("crm_operating_disbursement","paid_date",start,end);
    }
    List<AmountDay> customerRefundDays(LocalDate start,LocalDate end) {
        return localCashDays("crm_customer_refund","actual_date",start,end);
    }
    // Both identifiers are compile-time constants supplied by methods above, never request input.
    private List<AmountDay> localCashDays(String table,String col,LocalDate start,LocalDate end){
        var q=db.createNativeQuery("select "+col+",sum(amount) from "+table+" where "+col+
                ">=:start and "+col+"<:end group by "+col)
            .setParameter("start",start).setParameter("end",end).setHint("jakarta.persistence.query.timeout",2500);
        @SuppressWarnings("unchecked") List<Object[]> rows=q.getResultList();
        return rows.stream().map(r->new AmountDay(localDate(r[0]),money(r[1]))).toList();
    }

    ValuationPair valuationPair(LocalDate start,LocalDate end){
        var rows=db.createQuery("select v from InventoryValuationObservation v where v.asOfDate in (:opening,:closing)",
                InventoryValuationObservation.class)
                .setParameter("opening",start.minusDays(1)).setParameter("closing",end.minusDays(1)).getResultList();
        BigDecimal open=null,close=null;
        for(var row:rows) {
            if(row.asOfDate.equals(start.minusDays(1)))open=row.valueAmount;
            if(row.asOfDate.equals(end.minusDays(1)))close=row.valueAmount;
        }
        return new ValuationPair(open,close);
    }

    List<InventoryDemand> inventoryDemand(LocalDate today,Instant start,Instant w2,Instant w3,Instant w4,Instant end){
        var q=db.createNativeQuery("""
            with demand as (
                select s.product_id,
                    sum(case when s.posted_at < :w2 then s.quantity else 0 end) as week1,
                    sum(case when s.posted_at >= :w2 and s.posted_at < :w3 then s.quantity else 0 end) as week2,
                    sum(case when s.posted_at >= :w3 and s.posted_at < :w4 then s.quantity else 0 end) as week3,
                    sum(case when s.posted_at >= :w4 then s.quantity else 0 end) as week4
                from crm_sale s where s.posted_at>=:start and s.posted_at<:end
                group by s.product_id
            ), coverage as (
                select m.product_id,sum(m.quantity) as quantity
                from crm_stock_movement m
                join demand d on d.product_id=m.product_id
                left join crm_stock_trace t on t.ledger_id=m.id
                left join crm_stock_identity i on i.id=t.identity_id
                left join crm_warehouse w on w.code=m.warehouse
                where (i.expiry_date is null or i.expiry_date>=:today)
                and (w.code is null or w.active=true)
                group by m.product_id
            )
            select p.sku,p.name,coalesce(c.quantity,0),d.week1,d.week2,d.week3,d.week4
            from demand d join crm_product p on p.id=d.product_id left join coverage c on c.product_id=d.product_id
            where p.active=true and d.week1>0 and d.week2>0 and d.week3>0 and d.week4>0
            order by (d.week1+d.week2+d.week3+d.week4)/2.0-coalesce(c.quantity,0) desc,p.id asc
            """).setParameter("start",start).setParameter("w2",w2).setParameter("w3",w3).setParameter("w4",w4)
            .setParameter("today",today).setParameter("end",end).setMaxResults(12).setHint("jakarta.persistence.query.timeout",2500);
        @SuppressWarnings("unchecked") List<Object[]> rows=q.getResultList();
        return rows.stream().map(r->new InventoryDemand((String)r[0],(String)r[1],num(r[2]),num(r[3]),num(r[4]),num(r[5]),num(r[6]))).toList();
    }

    List<Aggregate> products(Instant start,Instant end){
        return query(ENTRIES+"""
            select e.product_id,p.name,p.sku,sum(e.revenue),sum(e.cost) from entries e
            left join crm_product p on p.id=e.product_id
            group by e.product_id,p.name,p.sku
            order by sum(e.revenue-e.cost) desc,e.product_id
            """,start,end,DIMENSION_LIMIT,r->aggregate(r,"Product"));
    }
    List<Aggregate> customers(Instant start,Instant end){
        return query(ENTRIES+"""
            select e.customer_id,c.name,c.company,sum(e.revenue),sum(e.cost) from entries e
            left join crm_contact c on c.id=e.customer_id
            group by e.customer_id,c.name,c.company
            order by sum(e.revenue-e.cost) desc,e.customer_id
            """,start,end,DIMENSION_LIMIT,r->aggregate(r,"Customer"));
    }
    List<CategoryAggregate> categories(Instant start,Instant end) {
        return query(ENTRIES+"""
            select coalesce(nullif(trim(p.category),''),'Uncategorized') as category_label,
                   sum(e.revenue),sum(e.cost)
            from entries e left join crm_product p on p.id=e.product_id
            group by coalesce(nullif(trim(p.category),''),'Uncategorized')
            order by sum(e.revenue-e.cost) desc,category_label asc
            """,start,end,DIMENSION_LIMIT,r->new CategoryAggregate((String)r[0],money(r[1]),money(r[2])));
    }
    CollectionsCohort collectionsDue(LocalDate start,LocalDate end,Instant cutoff) {
        var row=(Object[])db.createNativeQuery("""
            with due_cohort(sale_id,amount) as (
                select l.sale_id,l.total from crm_invoice i join crm_invoice_line l on l.invoice_id=i.id
                where i.due_date >= :fromDate and i.due_date < :endDate and i.issued_at < :cutoff
                union all
                select i.sale_id,i.total from crm_invoice i
                where i.due_date >= :fromDate and i.due_date < :endDate and i.issued_at < :cutoff
                and not exists(select 1 from crm_invoice_line l where l.invoice_id=i.id)
            ), receipts_by_sale(sale_id,amount) as (
                select p.sale_id,sum(p.amount) from crm_sale_payment p
                join due_cohort d on d.sale_id=p.sale_id
                where p.recorded_at < :cutoff group by p.sale_id
            ), credits_by_sale(sale_id,amount) as (
                select r.sale_id,sum(r.total) from crm_sales_return r
                join due_cohort d on d.sale_id=r.sale_id
                where r.recorded_at < :cutoff group by r.sale_id
            )
            , refunds_by_sale(sale_id,amount) as (
                select r.sale_id,sum(r.amount) from crm_customer_refund r
                join due_cohort d on d.sale_id=r.sale_id
                where r.actual_date < :endDate and r.recorded_at < :cutoff group by r.sale_id
            )
            select count(*), coalesce(sum(d.amount-coalesce(c.amount,0)),0),
                coalesce(sum(coalesce(p.amount,0)-coalesce(f.amount,0)),0)
            from due_cohort d left join receipts_by_sale p on p.sale_id=d.sale_id
                left join credits_by_sale c on c.sale_id=d.sale_id
                left join refunds_by_sale f on f.sale_id=d.sale_id
            """).setParameter("fromDate",start).setParameter("endDate",end).setParameter("cutoff",cutoff)
            .setHint("jakarta.persistence.query.timeout",2500).getSingleResult();
        return new CollectionsCohort(((Number)row[0]).longValue(),money(row[1]),money(row[2]));
    }
    private <T> List<T> query(String sql,Instant start,Instant end,int cap,Function<Object[],T> row){
        var query=db.createNativeQuery(sql).setParameter("start",start).setParameter("end",end)
            .setHint("jakarta.persistence.query.timeout",2500);
        if(cap>0)query.setMaxResults(cap);
        @SuppressWarnings("unchecked")
        List<Object[]> rows=query.getResultList();
        return rows.stream().map(row).toList();
    }
    private static Aggregate aggregate(Object[] row,String fallback){
        long id=((Number)row[0]).longValue();
        return new Aggregate(id,row[1]==null?fallback+" #"+id:(String)row[1],(String)row[2],money(row[3]),money(row[4]));
    }
    private static LocalDate calendarDay(Object v){return LocalDate.ofEpochDay(((Number)v).longValue());}
    private static LocalDate localDate(Object value){return value instanceof LocalDate d?d:((java.sql.Date)value).toLocalDate();}
    private static long num(Object value){return ((Number)value).longValue();}
    private static BigDecimal money(Object n){return (n instanceof BigDecimal d?d:new BigDecimal(n.toString())).setScale(2,RoundingMode.HALF_UP);}
}
