package com.crmnew.dashboard;

import com.crmnew.catalog.Product;
import com.crmnew.catalog.StockMovement;
import com.crmnew.contacts.Contact;
import com.crmnew.expenses.Expense;
import com.crmnew.invoices.InvoiceRepository;
import com.crmnew.sales.Payment;
import com.crmnew.sales.Sale;
import com.crmnew.sales.SaleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DashboardOverviewServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-06T06:30:00Z");
    private final DashboardQueries queries = mock(DashboardQueries.class);
    private final SaleRepository sales = mock(SaleRepository.class);
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final DashboardOverviewService service = new DashboardOverviewService(queries, sales, invoices);

    @Test
    void emptyBaselineDoesNotPretendThereIsHistoryOrCustomerGrowth() {
        when(sales.receivables()).thenReturn(BigDecimal.ZERO);
        var overview = service.snapshot(7, NOW);
        assertThat(overview.trend()).hasSize(7).allSatisfy(day -> {
            assertThat(day.revenue()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(day.orders()).isZero();
        });
        assertThat(overview.funnel()).hasSize(7);
        assertThat(overview.kpis().get("outstandingInvoices").value()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(overview.kpis().get("outstandingInvoices").previous()).isNull();
        assertThat(overview.kpis().get("totalRevenue").previous()).isNull();
        assertThat(overview.kpis().get("totalRevenue").changePct()).isNull();
        assertThat(overview.coverage()).isEqualTo(new DashboardOverviewService.Coverage(true, false));
    }

    @Test
    void creditsReduceRecognizedRevenueAndGrossProfitOnCreditDayWithoutReducingCashReceipts() {
        var returnDate=Instant.parse("2026-12-06T05:00:00Z");
        when(queries.creditsBetween(any(),any())).thenReturn(List.of(new DashboardQueries.Credit(
                1L,"CR-1",1L,new BigDecimal("100.00"),new BigDecimal("65.00"),returnDate)));
        var receipt=new Payment();
        receipt.reference="PAY-1";
        receipt.recordedAt=Instant.parse("2026-12-06T05:05:00Z");
        receipt.amount=new BigDecimal("15.00");
        when(queries.receiptsBetween(any(),any())).thenReturn(List.of(receipt));
        when(sales.receivables()).thenReturn(BigDecimal.ZERO);
        var snapshot=service.snapshot(7,NOW);
        var day=snapshot.trend().getLast();
        assertThat(day.revenue()).isEqualByComparingTo("-100.00");
        assertThat(day.grossProfit()).isEqualByComparingTo("-35.00");
        assertThat(day.collections()).isEqualByComparingTo("15.00");
        assertThat(day.orders()).isZero();
        assertThat(snapshot.kpis().get("todaySales").value()).isEqualByComparingTo("-100.00");
    }

    @Test
    void recordsCompareSameElapsedTimeAndSeparateReceiptsFromBookedExpenses() {
        var current = sale("2026-12-06T05:00:00Z", "100.00", "20.00", 2, "S1");
        var yesterdayEarly = sale("2026-12-05T04:00:00Z", "10.00", "5.00", 1, "S2");
        var yesterdayLate = sale("2026-12-05T12:00:00Z", "200.00", "5.00", 1, "S3");
        var previousRangeEarly = sale("2026-11-29T05:00:00Z", "100.00", "1.00", 1, "P1");
        var previousRangeLate = sale("2026-11-29T12:00:00Z", "300.00", "1.00", 1, "P2");
        var previousMonthLate = sale("2026-11-06T18:00:00Z", "400.00", "1.00", 1, "M1");
        var localMidnight = sale("2026-12-05T18:30:00Z", "20.00", "10.00", 1, "AT-MIDNIGHT");
        when(queries.salesBetween(any(), any())).thenReturn(List.of(current, yesterdayEarly, yesterdayLate, previousRangeEarly, previousRangeLate, previousMonthLate, localMidnight));
        when(sales.receivables()).thenReturn(new BigDecimal("315.00"));
        var receipt = new Payment();
        receipt.recordedAt = Instant.parse("2026-12-06T05:30:00Z");
        receipt.amount = new BigDecimal("45.00");
        receipt.reference = "R1";
        when(queries.receiptsBetween(any(), any())).thenReturn(List.of(receipt));
        var expense = new Expense();
        expense.expenseDate = LocalDate.of(2026, 12, 6);
        expense.recordedAt = Instant.parse("2026-12-06T05:00:00Z");
        expense.amount = new BigDecimal("12.00");
        expense.reference = "E1";
        when(queries.expensesBetween(any(), any())).thenReturn(List.of(expense));
        var move = new StockMovement();
        move.quantity = -3;
        move.reference = "MOVE";
        move.recordedAt = Instant.parse("2026-12-06T04:00:00Z");
        when(queries.movesBetween(any(), any())).thenReturn(List.of(move));
        var product = new Product();
        product.id = 90L;
        product.name = "Notebook";
        when(queries.products(any())).thenReturn(List.of(product));
        when(queries.productStock()).thenReturn(List.of(new DashboardQueries.ProductStock(90L, "Notebook", "NB1", new BigDecimal("20.00"), 3, 5, true)));
        when(queries.leadFunnel()).thenReturn(List.of(new DashboardQueries.StageTotal(Contact.Stage.QUALIFIED, 2L)));

        var overview = service.snapshot(7, NOW);
        var cards = overview.kpis();
        assertThat(cards.get("totalRevenue").value()).isEqualByComparingTo("330.00");
        assertThat(cards.get("totalRevenue").previous()).isEqualByComparingTo("100.00");
        assertThat(cards.get("totalRevenue").changePct()).isEqualByComparingTo("230.0");
        assertThat(cards.get("todaySales").value()).isEqualByComparingTo("120.00");
        assertThat(cards.get("todaySales").previous()).isEqualByComparingTo("10.00");
        assertThat(cards.get("monthlySales").previous()).isNull();
        assertThat(cards.get("inventoryValue").value()).isEqualByComparingTo("60.00");
        assertThat(cards.get("pendingCollections").previous()).isNull();

        var last = overview.trend().getLast();
        assertThat(last.date()).isEqualTo(LocalDate.of(2026, 12, 6));
        assertThat(last.revenue()).isEqualByComparingTo("120.00");
        assertThat(last.grossProfit()).isEqualByComparingTo("70.00");
        assertThat(last.netProfit()).isEqualByComparingTo("58.00");
        assertThat(last.collections()).isEqualByComparingTo("45.00");
        assertThat(last.expenses()).isEqualByComparingTo("12.00");
        assertThat(last.stockDelta()).isEqualTo(-3);
        assertThat(overview.stockRisks().getFirst().daysCover()).isEqualByComparingTo("4.2");
        assertThat(overview.topProducts().getFirst().label()).isEqualTo("Notebook");
        assertThat(overview.alerts()).hasSize(1);
        assertThat(overview.funnel()).contains(new DashboardOverviewService.Funnel("QUALIFIED", 2));
    }

    @Test
    void unknownDaysBeforeFirstDatedCustomerAreNotRenderedAsZero(){
        when(sales.receivables()).thenReturn(BigDecimal.ZERO);
        when(queries.customerDateCoverage(NOW)).thenReturn(new DashboardQueries.CustomerDateCoverage(
                Instant.parse("2026-12-04T09:00:00Z"),7L));
        when(queries.knownNewCustomers(any(),any())).thenReturn(List.of(
                new DashboardQueries.CustomerDateCount(LocalDate.of(2026,12,4),2),
                new DashboardQueries.CustomerDateCount(LocalDate.of(2026,12,6),1)));
        var overview=service.snapshot(7,NOW);
        var growth=overview.customerGrowth();
        assertThat(overview.coverage().customerGrowth()).isTrue();
        assertThat(growth.undatedRecords()).isEqualTo(7);
        assertThat(growth.datedNewCustomers()).isEqualTo(3);
        assertThat(growth.points()).extracting(DashboardOverviewService.CustomerGrowthPoint::count)
                .containsExactly(null,null,null,null,2L,0L,1L);
    }

    @Test
    void invalidWindowIsRejectedWithoutQueryingDatabase() {
        assertThatThrownBy(() -> service.snapshot(31, NOW)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verifyNoInteractions(queries, sales, invoices);
    }

    private static Sale sale(String time, String subtotal, String cost, long quantity, String reference) {
        var sale = new Sale();
        sale.postedAt = Instant.parse(time);
        sale.subtotal = new BigDecimal(subtotal);
        sale.unitCost = new BigDecimal(cost);
        sale.quantity = quantity;
        sale.productId = 90L;
        sale.reference = reference;
        return sale;
    }
}
