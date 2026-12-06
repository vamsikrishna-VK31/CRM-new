package com.crmnew.dashboard;

import com.crmnew.catalog.Product;
import com.crmnew.catalog.StockMovement;
import com.crmnew.contacts.Contact;
import com.crmnew.expenses.Expense;
import com.crmnew.invoices.InvoiceRepository;
import com.crmnew.sales.Payment;
import com.crmnew.sales.Sale;
import com.crmnew.sales.SaleRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DashboardOverviewService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Set<Integer> SUPPORTED_DAYS = Set.of(7, 30, 90);
    private final DashboardQueries queries;
    private final SaleRepository saleRepository;
    private final InvoiceRepository invoiceRepository;

    public DashboardOverviewService(DashboardQueries queries, SaleRepository saleRepository, InvoiceRepository invoiceRepository) {
        this.queries = queries;
        this.saleRepository = saleRepository;
        this.invoiceRepository = invoiceRepository;
    }

    public record Kpi(BigDecimal value, BigDecimal previous, BigDecimal changePct) {}
    public record Trend(LocalDate date, BigDecimal revenue, BigDecimal grossProfit, BigDecimal netProfit,
                        BigDecimal collections, long orders, BigDecimal expenses, long stockDelta) {}
    public record Funnel(String label, long value) {}
    public record TopProduct(String label, BigDecimal revenue, BigDecimal profit, long quantity) {}
    public record Debtor(String label, BigDecimal value) {}
    public record StockRisk(String label, String sku, long quantity, long reorderLevel, BigDecimal daysCover) {}
    public record Activity(String type, String label, Instant at) {}
    public record Alert(String severity, String title, String detail) {}
    public record Coverage(boolean invoices, boolean customerGrowth) {}
    public record CustomerGrowthPoint(LocalDate date, Long count) {}
    public record CustomerGrowth(List<CustomerGrowthPoint> points, LocalDate earliestDatedRecord,
                                 long undatedRecords, long datedNewCustomers, String note) {}

    public record Overview(int days, Instant asOf, Map<String, Kpi> kpis, List<Trend> trend,
                           List<Funnel> funnel, List<TopProduct> topProducts, List<Debtor> debtors,
                           List<StockRisk> stockRisks, List<Activity> activity, List<Alert> alerts, Coverage coverage,
                           CustomerGrowth customerGrowth) {}

    @Transactional(readOnly = true)
    public Overview overview(int days) {
        return snapshot(days, Instant.now());
    }

    Overview snapshot(int days, Instant asOf) {
        if (!SUPPORTED_DAYS.contains(days)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "days must be 7, 30, or 90");
        }
        ZonedDateTime now = asOf.atZone(BUSINESS_ZONE);
        LocalDate today = now.toLocalDate();
        LocalDate firstDate = today.minusDays(days - 1L);
        LocalDate previousFirstDate = firstDate.minusDays(days);
        LocalDate currentMonthStart = today.withDayOfMonth(1);
        LocalDate previousMonthStart = currentMonthStart.minusMonths(1);
        Instant currentStart = start(firstDate);
        Instant previousStart = start(previousFirstDate);
        Instant priorEnd = now.minusDays(days).toInstant();
        LocalDate previousMonthComparableDate = previousMonthStart.plusDays(today.getDayOfMonth() - 1L);
        Instant previousMonthEnd = previousMonthComparableDate.isBefore(currentMonthStart)
                ? previousMonthComparableDate.atTime(now.toLocalTime()).atZone(BUSINESS_ZONE).toInstant()
                : start(currentMonthStart);
        LocalDate salesFetchStart = previousFirstDate.isBefore(previousMonthStart) ? previousFirstDate : previousMonthStart;
        List<Sale> sales = queries.salesBetween(start(salesFetchStart), asOf);
        List<DashboardQueries.Credit> credits = queries.creditsBetween(start(salesFetchStart), asOf);
        List<Payment> receipts = queries.receiptsBetween(currentStart, asOf);
        List<Expense> expenses = queries.expensesBetween(previousFirstDate, today.plusDays(1));
        List<StockMovement> moves = queries.movesBetween(currentStart, asOf);
        List<Sale> currentSales = between(sales, currentStart, asOf);
        List<Sale> priorSales = between(sales, previousStart, priorEnd);
        var currentCredits = creditsBetween(credits, currentStart, asOf);
        var priorCredits = creditsBetween(credits, previousStart, priorEnd);
        // Expense documents have a date, not a transaction time; compare matched local business days.
        BigDecimal expenseTotal = expenseTotal(expenses, firstDate, today.plusDays(1));
        BigDecimal priorExpense = expenseTotal(expenses, previousFirstDate, firstDate);
        boolean hasExpenseBaseline = expenses.stream().anyMatch(e -> !e.expenseDate.isBefore(previousFirstDate)
                && e.expenseDate.isBefore(firstDate));
        BigDecimal revenue = revenue(currentSales).subtract(creditRevenue(currentCredits));
        BigDecimal gross = gross(currentSales).subtract(creditGross(currentCredits));
        BigDecimal priorRevenue = revenue(priorSales).subtract(creditRevenue(priorCredits));
        BigDecimal priorGross = gross(priorSales).subtract(creditGross(priorCredits));
        boolean hasPriorSales = !priorSales.isEmpty() || !priorCredits.isEmpty();
        List<Sale> todaySales = between(currentSales, start(today), asOf);
        List<Sale> yesterdaySales = between(sales, start(today.minusDays(1)), now.minusDays(1).toInstant());
        List<Sale> monthSales = between(sales, start(currentMonthStart), asOf);
        List<Sale> previousMonthSales = between(sales, start(previousMonthStart), previousMonthEnd);

        var todayCredits = creditsBetween(currentCredits,start(today),asOf);
        var yesterdayCredits = creditsBetween(credits,start(today.minusDays(1)),now.minusDays(1).toInstant());
        var monthCredits = creditsBetween(credits,start(currentMonthStart),asOf);
        var previousMonthCredits = creditsBetween(credits,start(previousMonthStart),previousMonthEnd);

        var stock = queries.productStock();
        BigDecimal inventoryValue = stock.stream().map(p -> p.unitCost().multiply(BigDecimal.valueOf(p.quantity())))
                .reduce(ZERO, BigDecimal::add);
        BigDecimal receivables = saleRepository.receivables();

        Map<String, Kpi> kpis = new LinkedHashMap<>();
        kpis.put("totalRevenue", kpi(revenue, hasPriorSales ? priorRevenue : null));
        kpis.put("grossProfit", kpi(gross, hasPriorSales ? priorGross : null));
        kpis.put("netProfit", kpi(gross.subtract(expenseTotal), !hasPriorSales && !hasExpenseBaseline
                ? null : priorGross.subtract(priorExpense)));
        kpis.put("todaySales", kpi(revenue(todaySales).subtract(creditRevenue(todayCredits)), yesterdaySales.isEmpty() && yesterdayCredits.isEmpty()
                ? null : revenue(yesterdaySales).subtract(creditRevenue(yesterdayCredits))));
        kpis.put("monthlySales", kpi(revenue(monthSales).subtract(creditRevenue(monthCredits)), previousMonthSales.isEmpty() && previousMonthCredits.isEmpty()
                ? null : revenue(previousMonthSales).subtract(creditRevenue(previousMonthCredits))));
        kpis.put("pendingCollections", kpi(receivables, null));
        kpis.put("inventoryValue", kpi(inventoryValue, null));
        kpis.put("outstandingInvoices", kpi(BigDecimal.valueOf(invoiceRepository.countOutstanding()), null));

        Map<Long, ProductFigures> productFigures = new HashMap<>();
        Map<LocalDate, Day> dayByDate = new TreeMap<>();
        for (LocalDate date = firstDate; !date.isAfter(today); date = date.plusDays(1)) dayByDate.put(date, new Day());
        List<Activity> activities = new ArrayList<>();
        for (Sale sale : currentSales) {
            var day = dayByDate.get(date(sale.postedAt));
            day.revenue = day.revenue.add(sale.subtotal);
            day.gross = day.gross.add(saleGross(sale));
            day.orders++;
            productFigures.computeIfAbsent(sale.productId, x -> new ProductFigures()).include(sale);
            activities.add(new Activity("SALE", "Sale " + sale.reference, sale.postedAt));
        }
        for (var credit : currentCredits) {
            var day = dayByDate.get(date(credit.at()));
            day.revenue = day.revenue.subtract(credit.subtotal());
            day.gross = day.gross.subtract(credit.subtotal().subtract(credit.productCost()));
            var figures = productFigures.computeIfAbsent(credit.productId(), x -> new ProductFigures());
            figures.revenue = figures.revenue.subtract(credit.subtotal());
            figures.profit = figures.profit.subtract(credit.subtotal().subtract(credit.productCost()));
            figures.quantity -= credit.quantity();
            activities.add(new Activity("SALES_CREDIT", "Sales credit " + credit.reference(), credit.at()));
        }
        for (Payment receipt : receipts) {
            var day = dayByDate.get(date(receipt.recordedAt));
            day.collections = day.collections.add(receipt.amount);
            activities.add(new Activity("PAYMENT", "Payment " + receipt.reference, receipt.recordedAt));
        }
        for (Expense expense : expenses) {
            var day = dayByDate.get(expense.expenseDate);
            if (day != null) {
                day.expenses = day.expenses.add(expense.amount);
                if (expense.recordedAt.isBefore(asOf)) {
                    activities.add(new Activity("EXPENSE", "Expense " + expense.reference, expense.recordedAt));
                }
            }
        }
        for (StockMovement movement : moves) {
            dayByDate.get(date(movement.recordedAt)).stockDelta += movement.quantity;
            activities.add(new Activity("INVENTORY", "Stock movement " + movement.reference, movement.recordedAt));
        }
        var chart = dayByDate.entrySet().stream().map(entry -> entry.getValue().toTrend(entry.getKey())).toList();

        var stages = new EnumMap<Contact.Stage, Long>(Contact.Stage.class);
        for (var row : queries.leadFunnel()) {
            if (row.stage() != null) stages.put(row.stage(), row.count());
        }
        var funnel = Arrays.stream(Contact.Stage.values())
                .map(stage -> new Funnel(stage.name(), stages.getOrDefault(stage, 0L))).toList();

        var risks = stock.stream()
                .filter(row -> row.active() && row.quantity() <= row.reorderLevel())
                .sorted(Comparator.comparingLong(DashboardQueries.ProductStock::quantity)
                        .thenComparing(DashboardQueries.ProductStock::sku))
                .limit(8).map(row -> {
                    var figures = productFigures.get(row.productId());
                    BigDecimal daysCover = figures == null || figures.quantity <= 0 ? null
                            : BigDecimal.valueOf(Math.max(0, row.quantity())).multiply(BigDecimal.valueOf(days))
                            .divide(BigDecimal.valueOf(figures.quantity), 1, RoundingMode.HALF_UP);
                    return new StockRisk(row.name(), row.sku(), row.quantity(), row.reorderLevel(), daysCover);
                }).toList();

        var alerts = new ArrayList<Alert>();
        for (StockRisk risk : risks) {
            String title = risk.quantity() <= 0 ? "Out of stock" : "Below reorder level";
            alerts.add(new Alert(risk.quantity() <= 0 ? "critical" : "warning", title,
                    risk.label() + " (" + risk.sku() + ") has " + risk.quantity()
                            + " units; reorder level " + risk.reorderLevel() + "."));
        }
        activities.sort(Comparator.comparing(Activity::at).reversed().thenComparing(Activity::label));
        var customerGrowth=customerGrowth(firstDate,today,asOf);
        return new Overview(days, asOf, Collections.unmodifiableMap(kpis), chart, funnel, topProducts(productFigures), debtors(),
                risks, activities.stream().limit(12).toList(), List.copyOf(alerts), new Coverage(true, customerGrowth.earliestDatedRecord()!=null),customerGrowth);
    }

    private CustomerGrowth customerGrowth(LocalDate first,LocalDate today,Instant asOf){
        var coverage=queries.customerDateCoverage(asOf);
        LocalDate earliest=coverage==null||coverage.firstKnown()==null?null:date(coverage.firstKnown());
        long undated=coverage==null?0:coverage.undated();
        Map<LocalDate,Long> counts=earliest==null?Map.of():queries.knownNewCustomers(start(first),asOf)
                .stream().collect(Collectors.toMap(DashboardQueries.CustomerDateCount::date,DashboardQueries.CustomerDateCount::count));
        var points=first.datesUntil(today.plusDays(1)).map(day->new CustomerGrowthPoint(day,
                earliest==null||day.isBefore(earliest)?null:counts.getOrDefault(day,0L))).toList();
        return new CustomerGrowth(points,earliest,undated,counts.values().stream().mapToLong(Long::longValue).sum(),
                "Counts currently retained customer records by original creation date, including converted leads. Undated or deleted records are not estimated.");
    }

    private List<TopProduct> topProducts(Map<Long, ProductFigures> productFigures) {
        var ids = productFigures.entrySet().stream().sorted(Map.Entry.<Long, ProductFigures>comparingByValue(
                        Comparator.comparing((ProductFigures f) -> f.revenue)).reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(8).map(Map.Entry::getKey).toList();
        Map<Long, Product> names = queries.products(ids).stream().collect(Collectors.toMap(p -> p.id, p -> p));
        return ids.stream().map(id -> {
            var f = productFigures.get(id);
            return new TopProduct(names.containsKey(id) ? names.get(id).name : "Product #" + id, money(f.revenue), money(f.profit), f.quantity);
        }).toList();
    }

    private List<Debtor> debtors() {
        var balances = queries.debtors();
        var names = queries.contacts(balances.stream().map(DashboardQueries.CustomerBalance::customerId).toList()).stream()
                .collect(Collectors.toMap(c -> c.id, c -> c.company == null || c.company.isBlank() ? c.name : c.company));
        return balances.stream().map(row -> new Debtor(names.getOrDefault(row.customerId(), "Customer #" + row.customerId()),
                money(row.amount()))).toList();
    }

    private static Kpi kpi(BigDecimal value, BigDecimal previous) {
        BigDecimal change = previous == null || previous.signum() == 0 ? null
                : value.subtract(previous).movePointRight(2).divide(previous.abs(), 1, RoundingMode.HALF_UP);
        return new Kpi(money(value), previous == null ? null : money(previous), change);
    }

    private static List<Sale> between(List<Sale> sales, Instant start, Instant end) {
        return sales.stream().filter(s -> !s.postedAt.isBefore(start) && s.postedAt.isBefore(end)).toList();
    }

    private static List<DashboardQueries.Credit> creditsBetween(List<DashboardQueries.Credit> credits, Instant start, Instant end) {
        return credits.stream().filter(c -> !c.at().isBefore(start) && c.at().isBefore(end)).toList();
    }
    private static BigDecimal creditRevenue(List<DashboardQueries.Credit> credits) {
        return credits.stream().map(DashboardQueries.Credit::subtotal).reduce(ZERO, BigDecimal::add);
    }
    private static BigDecimal creditGross(List<DashboardQueries.Credit> credits) {
        return credits.stream().map(c -> c.subtotal().subtract(c.productCost())).reduce(ZERO, BigDecimal::add);
    }
    private static BigDecimal expenseTotal(List<Expense> expenses, LocalDate start, LocalDate end) {
        return expenses.stream().filter(e -> !e.expenseDate.isBefore(start) && e.expenseDate.isBefore(end))
                .map(e -> e.amount).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal revenue(List<Sale> sales) {
        return sales.stream().map(s -> s.subtotal).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal gross(List<Sale> sales) {
        return sales.stream().map(DashboardOverviewService::saleGross).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal saleGross(Sale sale) {
        return sale.subtotal.subtract(sale.unitCost.multiply(BigDecimal.valueOf(sale.quantity)));
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static Instant start(LocalDate date) {
        return date.atStartOfDay(BUSINESS_ZONE).toInstant();
    }

    private static LocalDate date(Instant instant) {
        return instant.atZone(BUSINESS_ZONE).toLocalDate();
    }

    private static final class ProductFigures {
        BigDecimal revenue = ZERO;
        BigDecimal profit = ZERO;
        long quantity;
        void include(Sale s) {
            revenue = revenue.add(s.subtotal);
            profit = profit.add(saleGross(s));
            quantity += s.quantity;
        }
    }

    private static final class Day {
        BigDecimal revenue = ZERO;
        BigDecimal gross = ZERO;
        BigDecimal expenses = ZERO;
        BigDecimal collections = ZERO;
        long orders;
        long stockDelta;
        Trend toTrend(LocalDate date) {
            return new Trend(date, money(revenue), money(gross), money(gross.subtract(expenses)),
                    money(collections), orders, money(expenses), stockDelta);
        }
    }
}
