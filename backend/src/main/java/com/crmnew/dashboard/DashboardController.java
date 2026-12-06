package com.crmnew.dashboard;
import com.crmnew.contacts.*;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.sales.SaleRepository;
import com.crmnew.expenses.ExpenseRepository;
import java.time.*;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
@RestController @RequestMapping("/api/dashboard")
public class DashboardController {
 private final ContactRepository contacts;
 private final ProductRepository products;
 private final SaleRepository sales;
 private final ExpenseRepository expenses;
 private final DashboardOverviewService overview;
 public DashboardController(ContactRepository contacts,ProductRepository products,SaleRepository sales,ExpenseRepository expenses, DashboardOverviewService overview){this.overview=overview;this.contacts=contacts;this.products=products;this.sales=sales;this.expenses=expenses;}
 @GetMapping("/overview") public DashboardOverviewService.Overview overview(@RequestParam(defaultValue="30") int days){return overview.overview(days);}
 @GetMapping @Transactional(readOnly=true) public Map<String,Number> summary(){
 ZoneId zone=ZoneId.of("Asia/Kolkata");LocalDate today=LocalDate.now(zone);
 Instant end=today.plusDays(1).atStartOfDay(zone).toInstant();
 var outstanding=sales.receivables();
 return Map.ofEntries(Map.entry("totalLeads",contacts.countByKind(Contact.Kind.LEAD)),Map.entry("totalCustomers",contacts.countByKind(Contact.Kind.CUSTOMER)),Map.entry("activeProducts",products.countByActiveTrue()),Map.entry("totalOrders",sales.count()),Map.entry("totalRevenue",sales.revenue()),Map.entry("grossProfit",sales.grossProfit()),Map.entry("netProfit",sales.grossProfit().subtract(expenses.total())),Map.entry("pendingCollections",outstanding),Map.entry("accountsReceivable",outstanding),Map.entry("todayRevenue",sales.revenueBetween(today.atStartOfDay(zone).toInstant(),end)),Map.entry("monthlyRevenue",sales.revenueBetween(today.withDayOfMonth(1).atStartOfDay(zone).toInstant(),end)),Map.entry("yearlyRevenue",sales.revenueBetween(today.withDayOfYear(1).atStartOfDay(zone).toInstant(),end)));
 }
}
