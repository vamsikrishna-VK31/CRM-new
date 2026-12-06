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
    public record HealthFactor(String label,BigDecimal value,String unit,String method,String reason,Integer points,int maxPoints) {}
    public record BusinessHealth(Integer score,String reason,List<HealthFactor> factors) {}
    public record Month(YearMonth month,BigDecimal netSales,BigDecimal operatingProfit,long postedSales) {}
    public record ForecastCheck(int testedMonths,BigDecimal netSalesMae,BigDecimal naiveNetSalesMae,BigDecimal operatingProfitMae,
                                BigDecimal naiveOperatingProfitMae,String note) {}
    public record Forecast(YearMonth month,List<Month> sample,BigDecimal netSales,BigDecimal operatingProfit,
                           String method,String reason,ForecastCheck quality) {}
    public record CashPoint(LocalDate date,BigDecimal customerReceipts,BigDecimal customerRefunds,BigDecimal supplierRefunds,
                            BigDecimal supplierPayments,BigDecimal expenseDisbursements,BigDecimal netRecorded) {}
    public record CashFlow(CashPoint totals,List<CashPoint> points,String coverage) {}
    public record InventoryForecast(String sku,String product,long sellable,long observed28DayUnits,BigDecimal estimated14DayUnits,
                                    BigDecimal daysCover,long observedLowWeek,long observedHighWeek) {}
    public record Overview(int days,Period period,Period previousPeriod,Totals totals,Totals previous,List<Point> trend,
                           List<Dimension> products,List<Dimension> customers,List<CategoryDimension> categories,
                           Forecast forecast,BusinessHealth health,CashFlow cashFlow,List<InventoryForecast> inventoryForecast,
                           ObservedFinanceInputs.InputState inputs) {
        Overview withInputs(ObservedFinanceInputs.InputState state){
            return new Overview(days,period,previousPeriod,totals,previous,trend,products,customers,categories,forecast,
                    health,cashFlow,inventoryForecast,state);
        }
    }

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

    private static final class Cash {
        private BigDecimal receipts=ZERO,refunds=ZERO,supplierIn=ZERO,supplierOut=ZERO,expensesPaid=ZERO;
        void add(Cash day){
            receipts=receipts.add(day.receipts);refunds=refunds.add(day.refunds);supplierIn=supplierIn.add(day.supplierIn);
            supplierOut=supplierOut.add(day.supplierOut);expensesPaid=expensesPaid.add(day.expensesPaid);
        }
        CashPoint point(LocalDate date){
            return new CashPoint(date,receipts,refunds,supplierIn,supplierOut,expensesPaid,
                    receipts.add(supplierIn).subtract(refunds).subtract(supplierOut).subtract(expensesPaid));
        }
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Overview view(int days){
        if(!PERIODS.contains(days)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose 7, 30, or 90 days");
        LocalDate today=LocalDate.now(ZONE),start=today.minusDays(days),prior=start.minusDays(days);
        YearMonth month=YearMonth.from(today);
        LocalDate historyStart=month.minusMonths(12).atDay(1);
        LocalDate earliest=prior.isBefore(historyStart)?prior:historyStart;
        Instant begin=instant(earliest),end=instant(today);
        Map<LocalDate,Bucket> byDate=new HashMap<>();
        queries.salesDays(begin,end).forEach(s->{
            Bucket b=bucket(byDate,s.date());b.sales=s.revenue();b.cost=s.cost();b.count=s.postedSales();
        });
        queries.receiptDays(instant(prior),end).forEach(r->bucket(byDate,r.date()).receipts=r.amount());
        queries.expenseDays(earliest,today).forEach(e->bucket(byDate,e.date()).expenses=e.amount());
        List<Point> trend=start.datesUntil(today).map(d->bucket(byDate,d).point(d)).toList();
        List<Dimension> products=queries.products(instant(start),end).stream().map(FinanceAnalyticsService::dimension).toList();
        List<Dimension> customers=queries.customers(instant(start),end).stream().map(FinanceAnalyticsService::dimension).toList();
        List<CategoryDimension> categories=queries.categories(instant(start),end).stream()
            .map(a->new CategoryDimension(a.category(),a.category(),a.revenue(),a.cost(),
                a.revenue().subtract(a.cost()),margin(a.revenue().subtract(a.cost()),a.revenue()))).toList();
        Totals totals=sum(byDate,start,today).totals(),previous=sum(byDate,prior,start).totals();
        var debt=queries.collectionsDue(start,today,end);
        var valuations=queries.valuationPair(start,today);
        List<InventoryForecast> inventory=queries.inventoryDemand(today,instant(today.minusDays(28)),instant(today.minusDays(21)),
                instant(today.minusDays(14)),instant(today.minusDays(7)),end).stream().map(FinanceAnalyticsService::inventory).toList();
        return new Overview(days,new Period(start,today.minusDays(1)),new Period(prior,start.minusDays(1)),
            totals,previous,trend,products,customers,categories,forecast(byDate,month),health(totals,previous,debt,valuations,days),
            cashFlow(byDate,start,today,end),inventory,null);
    }

    private CashFlow cashFlow(Map<LocalDate,Bucket> ledger,LocalDate start,LocalDate today,Instant end){
        Map<LocalDate,Cash> amounts=new TreeMap<>();
        start.datesUntil(today).forEach(d->{Cash cash=new Cash();cash.receipts=ledger.get(d).receipts;amounts.put(d,cash);});
        queries.supplierCashDays(instant(start),end).forEach(row->{
            Cash day=amounts.get(row.date());day.supplierIn=row.supplierRefunds();day.supplierOut=row.supplierPayments();
        });
        queries.disbursementDays(start,today).forEach(row->amounts.get(row.date()).expensesPaid=row.amount());
        queries.customerRefundDays(start,today).forEach(row->amounts.get(row.date()).refunds=row.amount());
        Cash total=new Cash();amounts.values().forEach(total::add);
        return new CashFlow(total.point(null),amounts.entrySet().stream().map(e->e.getValue().point(e.getKey())).toList(),
            "Recorded receipts and supplier settlements use their CRM posting date; refunds and paid expenses use their documented payment date. "
            +"Unrecorded transactions, opening/closing bank balances, and financing flows are not included. Booked expenses and non-cash credits are excluded.");
    }

    private static InventoryForecast inventory(FinanceAnalyticsQueries.InventoryDemand row){
        long observed=row.week1()+row.week2()+row.week3()+row.week4();
        long low=Math.min(Math.min(row.week1(),row.week2()),Math.min(row.week3(),row.week4()));
        long high=Math.max(Math.max(row.week1(),row.week2()),Math.max(row.week3(),row.week4()));
        long sellable=Math.max(0,row.sellable());
        BigDecimal estimated=BigDecimal.valueOf(observed).divide(BigDecimal.valueOf(2),1,RoundingMode.HALF_UP);
        BigDecimal cover=BigDecimal.valueOf(sellable).multiply(BigDecimal.valueOf(28))
                .divide(BigDecimal.valueOf(observed),1,RoundingMode.HALF_UP);
        return new InventoryForecast(row.sku(),row.name(),sellable,observed,estimated,cover,low,high);
    }

    private static BusinessHealth health(Totals current,Totals previous,FinanceAnalyticsQueries.CollectionsCohort due,
                                         FinanceAnalyticsQueries.ValuationPair values,int days) {
        BigDecimal growth=margin(current.netSales().subtract(previous.netSales()),previous.netSales());
        BigDecimal collection=due.count()>0 && due.receipts().signum()>=0 && due.receipts().compareTo(due.collectible())<=0
            ? margin(due.receipts(),due.collectible()) : null;
        BigDecimal turnover=null;
        if(values.opening()!=null&&values.closing()!=null&&values.opening().add(values.closing()).signum()>0&&current.netCost().signum()>=0)
            turnover=current.netCost().multiply(BigDecimal.valueOf(730))
                .divide(values.opening().add(values.closing()).multiply(BigDecimal.valueOf(days)),2,RoundingMode.HALF_UP);
        var factors=List.of(
            factor("Revenue growth",growth,"%","Matched-period net sales growth. −10% earns 0; +10% earns 25.",
                "The comparison period has no positive net sales.",-10,10),
            factor("Invoice collection rate",collection,"%","Net receipts recorded by the cutoff on invoices due this period, divided by their billed amount less credits. 0–100% maps to 0–25 points.",
                "There is no measurable collectible balance for this invoice cohort.",0,100),
            factor("Inventory turnover",turnover,"annualized turns","Period net cost of sales ÷ average of verified opening and closing valuations, annualized. 0–8 turns maps to 0–25 points.",
                "Needs aligned actual-cost valuations on both dates, a positive average, and nonnegative net cost of sales.",0,8),
            factor("Gross margin",current.grossMarginPct(),"%","Gross profit as a percentage of net sales. 0–40% maps to 0–25 points.",
                "This period has no positive net sales.",0,40)
        );
        Integer score=factors.stream().anyMatch(f->f.points()==null)?null:factors.stream().mapToInt(HealthFactor::points).sum();
        return new BusinessHealth(score,score==null?"A composite score needs all four measurements."
                :"Four equally weighted planning benchmarks. Targets are illustrative, not calibrated to an industry.",factors);
    }

    private static HealthFactor factor(String name,BigDecimal value,String unit,String method,String reason,int low,int high){
        Integer points=null;
        if(value!=null)
            points=value.subtract(BigDecimal.valueOf(low)).multiply(BigDecimal.valueOf(25))
                    .divide(BigDecimal.valueOf(high-low),0,RoundingMode.HALF_UP)
                    .max(BigDecimal.ZERO).min(BigDecimal.valueOf(25)).intValueExact();
        return new HealthFactor(name,value,unit,method,value==null?reason:null,points,25);
    }

    private static Forecast forecast(Map<LocalDate,Bucket> byDate,YearMonth month){
        List<Month> history=new ArrayList<>(12);
        for(int back=12;back>=1;back--){
            YearMonth ym=month.minusMonths(back);
            Bucket b=sum(byDate,ym.atDay(1),ym.plusMonths(1).atDay(1));
            history.add(new Month(ym,b.sales,b.operating(),b.count));
        }
        var sample=List.copyOf(history.subList(history.size()-3,history.size()));
        var method="The estimate is the mean of the previous three closed calendar months. It is not a cash forecast.";
        var quality=backtest(history);
        if(sample.stream().anyMatch(s->s.postedSales()<1))
            return new Forecast(month,sample,null,null,method,
                    "Forecasts need posted sales in each of the previous three calendar months.",quality);
        return new Forecast(month,sample,averageNetSales(sample),averageOperatingProfit(sample),method,null,quality);
    }

    private static ForecastCheck backtest(List<Month> history){
        int n=0;
        BigDecimal sales=ZERO,naiveSales=ZERO,profit=ZERO,naiveProfit=ZERO;
        for(int i=3;i<history.size();i++){
            var sample=history.subList(i-3,i);
            var actual=history.get(i);
            var previous=history.get(i-1);
            if(actual.postedSales()<1||sample.stream().anyMatch(s->s.postedSales()<1))continue;
            n++;
            sales=sales.add(averageNetSales(sample).subtract(actual.netSales()).abs());
            profit=profit.add(averageOperatingProfit(sample).subtract(actual.operatingProfit()).abs());
            naiveSales=naiveSales.add(previous.netSales().subtract(actual.netSales()).abs());
            naiveProfit=naiveProfit.add(previous.operatingProfit().subtract(actual.operatingProfit()).abs());
        }
        if(n<3)return new ForecastCheck(n,null,null,null,null,
                "At least three prior forecasts with actual posted sales are needed to report forecast quality.");
        return new ForecastCheck(n,mean(sales,n),mean(naiveSales,n),mean(profit,n),mean(naiveProfit,n),
                "Each closed target month was held out from its training months. Lower mean absolute error is better; the baseline repeats the last actual month. "
                +"Months without posted sales are not treated as measured demand. Historical data can be restated, so this is not a live forecast guarantee.");
    }
    private static BigDecimal averageNetSales(List<Month> sample){
        return mean(sample.stream().map(Month::netSales).reduce(ZERO,BigDecimal::add),sample.size());
    }
    private static BigDecimal averageOperatingProfit(List<Month> sample){
        return mean(sample.stream().map(Month::operatingProfit).reduce(ZERO,BigDecimal::add),sample.size());
    }
    private static BigDecimal mean(BigDecimal total,int n){return total.divide(BigDecimal.valueOf(n),2,RoundingMode.HALF_UP);}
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
