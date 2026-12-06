package com.crmnew.analytics;

import com.crmnew.catalog.Product;
import com.crmnew.contacts.Contact;
import com.crmnew.expenses.Expense;
import com.crmnew.sales.Payment;
import com.crmnew.sales.Sale;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:finance_analytics_tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=finance-test-secret-32-bytes-only-do-not-use",
    "crm.admin-password=FinanceIntegrationTestPassword"
})
@AutoConfigureMockMvc
@Transactional
class FinanceAnalyticsIntegrationTest {
    private static final ZoneId IST=ZoneId.of("Asia/Kolkata");
    @Autowired EntityManager db;
    @Autowired JdbcTemplate sql;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test void authenticatesAndRejectsInvalidWindows() throws Exception {
        mvc.perform(get("/api/analytics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/analytics?days=10").header("Authorization",login())).andExpect(status().isBadRequest());
    }

    @Test void aggregatesByIstDateAndDoesNotTreatNoncashCreditAsCashMovement() throws Exception {
        LocalDate today=LocalDate.now(IST),yesterday=today.minusDays(1);
        var sale=sale("AN-SALE",yesterday.atTime(0,30).atZone(IST).toInstant(),100,2);
        sale("AN-PRIOR",yesterday.minusDays(7).atTime(12,0).atZone(IST).toInstant(),200,1);
        Payment p=new Payment();p.saleId=sale.id;p.reference="AN-PAY";p.amount=bd(100);p.method=Payment.Method.UPI;
        p.recordedAt=yesterday.atTime(0,45).atZone(IST).toInstant();p.recordedBy="admin";db.persist(p);
        expense("AN-EXP",yesterday,50);db.flush();
        sql.update("""
            insert into crm_sales_return(reference,sale_id,product_id,warehouse,quantity,subtotal,tax,total,product_cost,reason,recorded_at,recorded_by)
            values (?,?,?,?,?,?,?,?,?,?,?,?)
            ""","AN-RETURN",sale.id,sale.productId,"MAIN",1,bd(100),bd(0),bd(100),bd(60),"Sample return",yesterday.atTime(14,0).atZone(IST).toOffsetDateTime(),"admin");

        // Count only cash and credits recorded by close. The invoice denominator is reduced by the non-cash credit.
        sql.update("""
            insert into crm_invoice (sale_id,invoice_number,sale_reference,customer_id,issued_date,due_date,issued_at,issued_by,subtotal,tax,total)
            values (?,?,?,?,?,?,?,?,?,?,?)
            """,sale.id,"INV-AN-TEST",sale.reference,sale.customerId,yesterday,yesterday,
            yesterday.atTime(0,30).atZone(IST).toOffsetDateTime(),"admin",bd(200),bd(0),bd(200));

        mvc.perform(get("/api/analytics?days=7").header("Authorization",login()))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.period.through").value(yesterday.toString()))
            .andExpect(jsonPath("$.totals.netSales").value(100)).andExpect(jsonPath("$.totals.netCost").value(60))
            .andExpect(jsonPath("$.totals.grossProfit").value(40)).andExpect(jsonPath("$.totals.operatingProfit").value(-10))
            .andExpect(jsonPath("$.totals.recordedReceipts").value(100)).andExpect(jsonPath("$.totals.bookedExpenses").value(50))
            .andExpect(jsonPath("$.totals.postedSales").value(1))
            .andExpect(jsonPath("$.cashFlow.totals.netRecorded").value(100))
            .andExpect(jsonPath("$.cashFlow.totals.expenseDisbursements").value(0))
            .andExpect(jsonPath("$.cashFlow.totals.customerRefunds").value(0))
            .andExpect(jsonPath("$.trend[6].date").value(yesterday.toString()))
            .andExpect(jsonPath("$.trend[6].netSales").value(100))
            .andExpect(jsonPath("$.products[0].grossMarginPct").value(40))
            .andExpect(jsonPath("$.customers[0].grossProfit").value(40))
            .andExpect(jsonPath("$.categories[0].label").value("Office furniture"))
            .andExpect(jsonPath("$.categories[0].grossProfit").value(40))
            .andExpect(jsonPath("$.health.score").value(nullValue()))
            .andExpect(jsonPath("$.health.factors[0].value").value(-50))
            .andExpect(jsonPath("$.health.factors[1].value").value(100))
            .andExpect(jsonPath("$.health.factors[2].value").value(nullValue()))
            .andExpect(jsonPath("$.health.factors[3].value").value(40))
            .andExpect(jsonPath("$.forecast.netSales").value(nullValue()));
    }

    @Test void forecastsOnlyFromThreeClosedMonths() throws Exception {
        var period=YearMonth.now(IST);
        for(int i=1;i<=3;i++){
            LocalDate day=period.minusMonths(i).atDay(8);
            sale("FORECAST-"+i,day.atTime(12,0).atZone(IST).toInstant(),100*i,1);
            expense("MONTH-"+i,day,50);
        }
        // Current calendar date's records are excluded from the closed-days comparison and forecast.
        sale("TODAY-OUT",LocalDate.now(IST).atTime(12,0).atZone(IST).toInstant(),9999,1);
        db.flush();
        mvc.perform(get("/api/analytics?days=90").header("Authorization",login()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.forecast.month").value(period.toString()))
            .andExpect(jsonPath("$.forecast.netSales").value(200))
            .andExpect(jsonPath("$.forecast.operatingProfit").value(90))
            .andExpect(jsonPath("$.forecast.sample.length()").value(3))
            .andExpect(jsonPath("$.forecast.sample[0].month").value(period.minusMonths(3).toString()));
    }

    @Test void usesRollingActualMonthHoldoutsAndComparesToLastActualBaseline() throws Exception {
        var period=YearMonth.now(IST);
        for(int i=1;i<=6;i++){
            LocalDate day=period.minusMonths(i).atDay(6);
            sale("HOLDOUT-"+i,day.atTime(12,0).atZone(IST).toInstant(),100*i,1);
        }
        db.flush();
        mvc.perform(get("/api/analytics?days=90").header("Authorization",login())).andExpect(status().isOk())
            .andExpect(jsonPath("$.forecast.netSales").value(200))
            .andExpect(jsonPath("$.forecast.quality.testedMonths").value(3))
            .andExpect(jsonPath("$.forecast.quality.netSalesMae").value(200))
            .andExpect(jsonPath("$.forecast.quality.naiveNetSalesMae").value(100));
    }

    @Test void verifiedExpenseDisbursementsUsePaymentDateAndCannotExceedBooking() throws Exception {
        var today=LocalDate.now(IST);
        var date=today.minusDays(1);
        expense("CASH-EXPENSE",date.minusDays(5),50);db.flush();
        var token=login();
        var body=new java.util.LinkedHashMap<String,Object>(Map.of(
            "expenseReference","CASH-EXPENSE","paidDate",date.toString(),"amount","30.00",
            "reference","Confirmed-neft","paymentAlreadySent",true));
        record("/api/analytics/expense-disbursements",token,body,200);
        record("/api/analytics/expense-disbursements",token,body,200);
        body.put("amount","20.00");
        record("/api/analytics/expense-disbursements",token,body,409);
        body.put("reference","Another-neft");
        body.put("amount","21.00");
        record("/api/analytics/expense-disbursements",token,body,409);
        body.put("amount","20.00");body.put("paymentAlreadySent",false);
        record("/api/analytics/expense-disbursements",token,body,400);
        mvc.perform(get("/api/analytics?days=7").header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.totals.bookedExpenses").value(50))
            .andExpect(jsonPath("$.cashFlow.totals.expenseDisbursements").value(30))
            .andExpect(jsonPath("$.cashFlow.totals.netRecorded").value(-30))
            .andExpect(jsonPath("$.cashFlow.points[1].expenseDisbursements").value(0))
            .andExpect(jsonPath("$.cashFlow.points[6].expenseDisbursements").value(30));
    }

    @Test void scoreRequiresActualCostBoundaryValuationsAndUsesAllFourComponents() throws Exception {
        var today=LocalDate.now(IST);
        var date=today.minusDays(1);
        var current=sale("SCORE-PRESENT",date.atTime(12,0).atZone(IST).toInstant(),100,1);
        sale("SCORE-PRIOR",today.minusDays(8).atTime(12,0).atZone(IST).toInstant(),200,1);
        Payment pay=new Payment();pay.saleId=current.id;pay.reference="SCORE-PAY";pay.amount=bd(100);pay.method=Payment.Method.CASH;
        pay.recordedAt=current.postedAt;pay.recordedBy="admin";db.persist(pay);db.flush();
        sql.update("""
            insert into crm_invoice(sale_id,invoice_number,sale_reference,customer_id,issued_date,due_date,issued_at,issued_by,subtotal,tax,total)
            values (?,?,?,?,?,?,?,?,?,?,?)
            """,current.id,"INV-SCORE",current.reference,current.customerId,date,date,
            date.atTime(12,0).atZone(IST).toOffsetDateTime(),"admin",bd(100),bd(0),bd(100));
        var token=login();
        Map<String,Object> close=Map.of("asOfDate",date.toString(),"valueAmount","6000.00","sourceReference","MONTH-END-B",
            "actualCostVerified",true);
        record("/api/analytics/inventory-valuations",token,close,200);
        mvc.perform(get("/api/analytics?days=7").header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.health.score").value(nullValue()));
        Map<String,Object> open=Map.of("asOfDate",today.minusDays(8).toString(),"valueAmount","6000.00","sourceReference","MONTH-END-A",
            "actualCostVerified",true);
        record("/api/analytics/inventory-valuations",token,open,200);
        record("/api/analytics/inventory-valuations",token,open,200);
        record("/api/analytics/inventory-valuations",token,
            Map.of("asOfDate",today.minusDays(8).toString(),"valueAmount","5900.00","sourceReference","OVERWRITE",
                "actualCostVerified",true),409);
        mvc.perform(get("/api/analytics?days=7").header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.health.score").value(52))
            .andExpect(jsonPath("$.health.factors[2].value").value(0.52))
            .andExpect(jsonPath("$.health.factors[2].points").value(2))
            .andExpect(jsonPath("$.inputs.closingValuation.sourceReference").value("MONTH-END-B"));
    }

    @Test void consolidatedCashCountsBatchOnceAndRefundOnActualDate() throws Exception {
        var yesterday=LocalDate.now(IST).minusDays(1);
        var yesterdayAt=yesterday.atTime(12,0).atZone(IST).toOffsetDateTime();
        var sale=sale("CASH-REFUND",yesterdayAt.toInstant(),100,1);
        var p=new Payment();p.saleId=sale.id;p.reference="CASH-IN";p.amount=bd(100);p.method=Payment.Method.UPI;
        p.recordedAt=yesterdayAt.toInstant();p.recordedBy="admin";db.persist(p);db.flush();
        sql.update("""
            insert into crm_customer_refund(payment_id,sale_id,reference,amount,reason,actual_date,recorded_at,recorded_by)
            values (?,?,?,?,?,?,?,?)
            """,p.id,sale.id,"CUSTOMER-RETURN-PAYMENT",bd(20),"Already paid",yesterday.minusDays(1),yesterdayAt,"admin");
        sql.update("insert into crm_vendor(code,name,version) values (?,?,?)","TEST-LIABILITY","Cash vendor",0L);
        var vendor=sql.queryForObject("select id from crm_vendor where code='TEST-LIABILITY'",Long.class);
        for(String ref:java.util.List.of("CASH-ORDER-1","CASH-ORDER-2")){
            sql.update("""
                insert into crm_purchase_order(reference,vendor_id,warehouse,status,subtotal,created_at,created_by,version)
                values (?,?,?,?,?,?,?,?)
                """,ref,vendor,"MAIN","RECEIVED",bd(90),yesterdayAt,"admin",0L);
        }
        var first=sql.queryForObject("select id from crm_purchase_order where reference='CASH-ORDER-1'",Long.class);
        var second=sql.queryForObject("select id from crm_purchase_order where reference='CASH-ORDER-2'",Long.class);
        sql.update("insert into crm_supplier_cash_event(reference,kind,amount,recorded_at,actor) values (?,?,?,?,?)",
                "BATCH-CASH","BATCH",bd(75),yesterdayAt,"admin");
        sql.update("insert into crm_supplier_cash_event(reference,kind,amount,recorded_at,actor) values (?,?,?,?,?)",
                "SUPPLIER-OVERPAY-RETURN","REFUND",bd(15),yesterdayAt,"admin");
        String settlement="insert into crm_supplier_settlement(purchase_order_id,reference,type,amount,batch_reference,recorded_at,actor) values (?,?,?,?,?,?,?)";
        sql.update(settlement,first,"BATCH-ALLOC-1","PAYMENT",bd(50),"BATCH-CASH",yesterdayAt,"admin");
        sql.update(settlement,second,"BATCH-ALLOC-2","PAYMENT",bd(25),"BATCH-CASH",yesterdayAt,"admin");
        sql.update(settlement,second,"SUPPLIER-OVERPAY-RETURN","REFUND",bd(15),null,yesterdayAt,"admin");
        mvc.perform(get("/api/analytics?days=7").header("Authorization",login())).andExpect(status().isOk())
            .andExpect(jsonPath("$.cashFlow.totals.customerReceipts").value(100))
            .andExpect(jsonPath("$.cashFlow.totals.customerRefunds").value(20))
            .andExpect(jsonPath("$.cashFlow.points[5].customerRefunds").value(20))
            .andExpect(jsonPath("$.cashFlow.totals.supplierPayments").value(75))
            .andExpect(jsonPath("$.cashFlow.totals.supplierRefunds").value(15))
            .andExpect(jsonPath("$.cashFlow.totals.netRecorded").value(20))
            .andExpect(jsonPath("$.totals.netSales").value(100));
    }

    @Test void inventoryForecastOnlyUsesFourObservedWeeks() throws Exception {
        var today=LocalDate.now(IST);
        var first=sale("INVENTORY-DEMAND",today.minusDays(27).atTime(12,0).atZone(IST).toInstant(),100,2);
        for(int i=1;i<=3;i++){
            sale("INVENTORY-WEEK-"+i,today.minusDays(27-i*7).atTime(12,0).atZone(IST).toInstant(),100,i+2,first.productId);
        }
        var move=new com.crmnew.catalog.StockMovement();move.productId=first.productId;move.quantity=14L;move.reference="FORECAST-MOVE";
        move.warehouse="MAIN";move.recordedBy="admin";move.recordedAt=first.postedAt;db.persist(move);db.flush();
        mvc.perform(get("/api/analytics?days=7").header("Authorization",login())).andExpect(status().isOk())
           .andExpect(jsonPath("$.inventoryForecast.length()").value(1))
           .andExpect(jsonPath("$.inventoryForecast[0].observed28DayUnits").value(14))
           .andExpect(jsonPath("$.inventoryForecast[0].estimated14DayUnits").value(7))
           .andExpect(jsonPath("$.inventoryForecast[0].daysCover").value(28));
    }

    private void record(String path,String token,Map<String,Object> payload,int code)throws Exception{
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
            .header("Authorization",token).content(mapper.writeValueAsBytes(payload))).andExpect(status().is(code));
    }

    private Sale sale(String ref,Instant at,long unit,long units){
        return sale(ref,at,unit,units,null);
    }
    private Sale sale(String ref,Instant at,long unit,long units,Long productId){
        if(productId==null){
            Product product=new Product();product.sku=ref;product.name="Product "+ref;product.category="Office furniture";product.unitPrice=bd(unit);product.unitCost=bd(60);product.taxRate=bd(0);db.persist(product);
            productId=product.id;
        }
        Contact c=new Contact();c.name="Customer "+ref;c.kind=Contact.Kind.CUSTOMER;db.persist(c);
        Sale s=new Sale();s.reference=ref;s.customerId=c.id;s.productId=productId;s.warehouse="MAIN";
        s.quantity=units;s.unitPrice=bd(unit);s.unitCost=bd(60);s.subtotal=bd(unit*units);s.tax=bd(0);s.total=s.subtotal;s.paid=bd(0);
        s.postedAt=at;s.postedBy="admin";db.persist(s);return s;
    }
    private void expense(String ref,LocalDate date,long amount){
        Expense e=new Expense();e.reference=ref;e.category=Expense.Category.OFFICE;e.amount=bd(amount);e.expenseDate=date;
        e.description="Sample expense";e.recordedAt=date.atTime(12,0).atZone(IST).toInstant();e.recordedBy="admin";db.persist(e);
    }
    private String login()throws Exception{
        var r=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(Map.of("username","admin","password","FinanceIntegrationTestPassword"))))
            .andExpect(status().isOk()).andReturn();
        return "Bearer "+mapper.readTree(r.getResponse().getContentAsByteArray()).path("token").asText();
    }
    private static BigDecimal bd(long value){return BigDecimal.valueOf(value);}
}
