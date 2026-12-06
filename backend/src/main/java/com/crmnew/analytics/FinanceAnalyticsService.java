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
    public record Month(YearMonth month,BigDecimal netSales,BigDecimal operatingProfit,long postedSales) {}
    public record Forecast(YearMonth month,List<Month> sample,BigDecimal netSales,BigDecimal operatingProfit,String method,String reason) {}
    public record Overview(int days,Period period,Period previousPeriod,Totals totals,Totals previous,List<Point> trend,
                           List<Dimension> products,List<Dimension> customers,Forecast forecast) {}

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
        return new Overview(days,new Period(start,today.minusDays(1)),new Period(prior,start.minusDays(1)),
            sum(byDate,start,today).totals(),sum(byDate,prior,start).totals(),trend,products,customers,forecast(byDate,month));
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
