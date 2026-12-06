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
    private static BigDecimal money(Object n){return ((BigDecimal)n).setScale(2,RoundingMode.HALF_UP);}
}
