package com.crmnew.analytics;

import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class FinanceAnalyticsService {
    private static final ZoneId ZONE=ZoneId.of("Asia/Kolkata");
    private static final BigDecimal ZERO=BigDecimal.ZERO.setScale(2);
    private static final Set<Integer> PERIODS=Set.of(7,30,90);
    private final FinanceAnalyticsQueries queries;

    FinanceAnalyticsService(FinanceAnalyticsQueries queries){this.queries=queries;}

    public record Period(LocalDate from,LocalDate through) {}
    public record Totals(BigDecimal netSales,BigDecimal netCost,BigDecimal grossProfit,BigDecimal bookedExpenses,BigDecimal operatingProfit,
                         BigDecimal recordedReceipts,BigDecimal grossMarginPct,long postedSales) {}
    public record Point(LocalDate date,BigDecimal netSales,BigDecimal grossProfit,BigDecimal operatingProfit,
                        BigDecimal recordedReceipts,BigDecimal bookedExpenses) {}
    public record Dimension(long id,String label,String code,BigDecimal netSales,BigDecimal netCost,
                            BigDecimal grossProfit,BigDecimal grossMarginPct) {}
    public record CategoryDimension(String key,String label,BigDecimal netSales,BigDecimal netCost,BigDecimal grossProfit,BigDecimal grossMarginPct) {}
    public record HealthFactor(String label,BigDecimal value,String unit,String method,String reason) {}
    public record BusinessHealth(Integer score,String reason,List<HealthFactor> factors) {}
    public record Month(YearMonth month,BigDecimal netSales,BigDecimal operatingProfit,long postedSales) {}
    public record Forecast(YearMonth month,List<Month> sample,BigDecimal netSales,BigDecimal operatingProfit,String method,String reason) {}
    public record Overview(int days,Period period,Period previousPeriod,Totals totals,Totals previous,List<Point> trend,
                           List<Dimension> products,List<Dimension> customers,List<CategoryDimension> categories,
                           Forecast forecast,BusinessHealth health) {}

    private static final class Bucket {
        BigDecimal sales=ZERO,cost=ZERO,expenses=ZERO,receipts=ZERO;
        long count=0;
        void add(Bucket b){
            sales=sales.add(b.sales);cost=cost.add(b.cost);expenses=expenses.add(b.expenses);receipts=receipts.add(b.receipts);count+=b.count;
        }
        BigDecimal gross(){return sales.subtract(cost);}
        BigDecimal operating(){return gross().subtract(expenses);}
        Totals totals(){return new Totals(sales,cost,gross(),expenses,operating(),receipts,margin(gross(),sales),count);}
        Point point(LocalDate date){return new Point(date,sales,gross(),operating(),receipts,expenses);}
    }

    @Transactional(readOnly=true)
    public Overview view(int days){
        if(!PERIODS.contains(days)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose 7, 30, or 90 days");
        LocalDate today=LocalDate.now(ZONE),start=today.minusDays(days),prior=start.minusDays(days);
        YearMonth month=YearMonth.from(today);
        LocalDate historyStart=month.minusMonths(3).atDay(1);
        LocalDate earliest=prior.isBefore(historyStart)?prior:historyStart;
        Instant begin=instant(earliest),end=instant(today);
        Map<LocalDate,Bucket> byDate=new HashMap<>();
        queries.salesDays(begin,end).forEach(s->{
            Bucket b=bucket(byDate,s.date());b.sales=s.revenue();b.cost=s.cost();b.count=s.postedSales();
        });
        queries.receiptDays(begin,end).forEach(r->bucket(byDate,r.date()).receipts=r.amount());
        queries.expenseDays(earliest,today).forEach(e->bucket(byDate,e.date()).expenses=e.amount());
        List<Point> trend=start.datesUntil(today).map(d->bucket(byDate,d).point(d)).toList();
        List<Dimension> products=queries.products(instant(start),end).stream().map(FinanceAnalyticsService::dimension).toList();
        List<Dimension> customers=queries.customers(instant(start),end).stream().map(FinanceAnalyticsService::dimension).toList();
        List<CategoryDimension> categories=queries.categories(instant(start),end).stream()
            .map(a->new CategoryDimension(a.category(),a.category(),a.revenue(),a.cost(),
                a.revenue().subtract(a.cost()),margin(a.revenue().subtract(a.cost()),a.revenue()))).toList();
        Totals totals=sum(byDate,start,today).totals(),previous=sum(byDate,prior,start).totals();
        return new Overview(days,new Period(start,today.minusDays(1)),new Period(prior,start.minusDays(1)),
            totals,previous,trend,products,customers,categories,forecast(byDate,month),health(totals,previous,queries.collectionsDue(start,today,end)));
    }
    private static BusinessHealth health(Totals current,Totals previous,FinanceAnalyticsQueries.CollectionsCohort due) {
        BigDecimal growth=margin(current.netSales().subtract(previous.netSales()),previous.netSales());
        BigDecimal collection=due.count()>0 && due.receipts().compareTo(due.collectible())<=0
            ? margin(due.receipts(),due.collectible()) : null;
        return new BusinessHealth(null,
            "A composite score needs all four factors. Historical inventory valuation is not recorded, so inventory turnover cannot be calculated.",
            List.of(
                new HealthFactor("Revenue growth",growth,"%","Change in net sales vs the preceding period of the same length.",
                    growth==null?"The comparison period has no positive net sales.":null),
                new HealthFactor("Invoice collection rate",collection,"%","Cash received by the cutoff for invoices due in this period, divided by their total less non-cash credits posted by the cutoff.",
                    collection==null?"There is no measurable collectible balance for this invoice cohort.":null),
                new HealthFactor("Inventory turnover",null,"turns","Net cost of goods sold divided by average historical inventory value.",
                    "Stock movement quantities do not preserve historical valuation. Current product costs are not used as a substitute."),
                new HealthFactor("Gross margin",current.grossMarginPct(),"%","Gross profit divided by net sales; both exclude tax.",
                    current.grossMarginPct()==null?"This period has no positive net sales.":null)
            ));
    }
    private static Forecast forecast(Map<LocalDate,Bucket> byDate,YearMonth month){
        List<Month> sample=new ArrayList<>();
        BigDecimal sales=ZERO,profits=ZERO;
        for(int back=3;back>=1;back--){
            YearMonth ym=month.minusMonths(back);
            Bucket b=sum(byDate,ym.atDay(1),ym.plusMonths(1).atDay(1));
            sample.add(new Month(ym,b.sales,b.operating(),b.count));
            sales=sales.add(b.sales);profits=profits.add(b.operating());
        }
        String method="The estimate is the mean of the previous three closed calendar months. It is not a cash or inventory forecast.";
        if(sample.stream().anyMatch(s->s.postedSales()<1))
            return new Forecast(month,List.copyOf(sample),null,null,method,
                "Forecasts need posted sales in each of the previous three calendar months.");
        return new Forecast(month,List.copyOf(sample),avg(sales),avg(profits),method,null);
    }
    private static BigDecimal avg(BigDecimal total){return total.divide(BigDecimal.valueOf(3),2,RoundingMode.HALF_UP);}
    private static BigDecimal margin(BigDecimal gross,BigDecimal netSales){
        return netSales.signum()<=0?null:gross.multiply(BigDecimal.valueOf(100)).divide(netSales,1,RoundingMode.HALF_UP);
    }
    private static Dimension dimension(FinanceAnalyticsQueries.Aggregate a){
        BigDecimal gross=a.revenue().subtract(a.cost());
        return new Dimension(a.id(),a.label(),a.code(),a.revenue(),a.cost(),gross,margin(gross,a.revenue()));
    }
    private static Instant instant(LocalDate date){return date.atStartOfDay(ZONE).toInstant();}
    private static Bucket bucket(Map<LocalDate,Bucket> map,LocalDate date){return map.computeIfAbsent(date,k->new Bucket());}
    private static Bucket sum(Map<LocalDate,Bucket> map,LocalDate start,LocalDate end){
        Bucket b=new Bucket();
        start.datesUntil(end).forEach(d->{Bucket day=map.get(d);if(day!=null)b.add(day);});
        return b;
    }
}
