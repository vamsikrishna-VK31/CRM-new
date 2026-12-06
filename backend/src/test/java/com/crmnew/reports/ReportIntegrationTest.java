package com.crmnew.reports;

import com.crmnew.catalog.Product;
import com.crmnew.catalog.StockMovement;
import com.crmnew.contacts.Contact;
import com.crmnew.expenses.Expense;
import com.crmnew.sales.Payment;
import com.crmnew.sales.Sale;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.io.ByteArrayInputStream;
import java.util.zip.ZipInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:report_tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=report-test-secret-32-bytes-only-do-not-use",
    "crm.admin-password=ReportIntegrationTestPassword"
})
@AutoConfigureMockMvc
@Transactional
class ReportIntegrationTest {
    @Autowired EntityManager db;
    @Autowired JdbcTemplate sql;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void reportRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/reports/sales")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/reports/sales/export")).andExpect(status().isUnauthorized());
    }

    @Test void readsSixReportsFromRealDataAndExports() throws Exception {
        Instant when=Instant.parse("2026-01-09T18:30:00Z");
        Product p=new Product();p.name="Office desk";p.sku="DESK-A";p.unitCost=bd("70");p.unitPrice=bd("100");p.taxRate=bd("18");
        db.persist(p);
        Contact c=new Contact();c.name="Test Customer";c.kind=Contact.Kind.CUSTOMER;c.email="private@example.test";db.persist(c);
        StockMovement sm=new StockMovement();sm.productId=p.id;sm.warehouse="MAIN";sm.quantity=5;sm.recordedAt=when;sm.reference="IN-1";sm.recordedBy="admin";db.persist(sm);
        Sale s=new Sale();s.reference="SALE-1";s.customerId=c.id;s.productId=p.id;s.warehouse="MAIN";s.quantity=2;
        s.unitPrice=bd("100");s.unitCost=bd("70");s.subtotal=bd("200");s.tax=bd("36");s.total=bd("236");s.paid=bd("90");s.postedAt=when;s.postedBy="admin";db.persist(s);
        Payment pay=new Payment();pay.reference="PAY-1";pay.saleId=s.id;pay.amount=bd("90");pay.method=Payment.Method.BANK_TRANSFER;
        pay.recordedAt=when;pay.recordedBy="admin";db.persist(pay);
        Expense e=new Expense();e.reference="EXP-1";e.category=Expense.Category.RENT;e.amount=bd("50");e.expenseDate=LocalDate.parse("2026-01-10");
        e.description="Office";e.recordedAt=when;e.recordedBy="admin";db.persist(e);db.flush();
        String bearer=login();
        String query="?from=2026-01-10&to=2026-01-10";
        mvc.perform(get("/api/reports/sales"+query).header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.rows[0][0]").value("SALE-1")).andExpect(jsonPath("$.rows[0][8]").value(146));
        mvc.perform(get("/api/reports/inventory").header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0][7]").value(350));
        mvc.perform(get("/api/reports/profit"+query).header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0][5]").value(60)).andExpect(jsonPath("$.rows[0][6]").value(30));
        byte[] customerReport=mvc.perform(get("/api/reports/customers").header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0][1]").value("Test Customer")).andReturn().getResponse().getContentAsByteArray();
        assertFalse(new String(customerReport,java.nio.charset.StandardCharsets.UTF_8).contains("private@example.test"));
        mvc.perform(get("/api/reports/payments"+query).header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0][4]").value(90));
        mvc.perform(get("/api/reports/expenses"+query).header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0][4]").value(50));
        mvc.perform(get("/api/reports/expenses/export"+query+"&format=xlsx").header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(header().string("Content-Disposition","attachment; filename=\"expenses.xlsx\""));
        mvc.perform(get("/api/reports/sales?from=2026-01-11&to=2026-01-10").header("Authorization",bearer))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/customers?size=1000").header("Authorization",bearer))
            .andExpect(status().isBadRequest());
    }

    @Test void cashReportTotalsCoverAllPagesAndUseIstDateBoundaries() throws Exception {
        receipt("CASH-BEFORE","99","2026-01-09T18:29:59Z",Payment.Method.CASH);
        receipt("CASH-BEGIN","40.05","2026-01-09T18:30:00Z",Payment.Method.CASH);
        receipt("CASH-LATER","20.20","2026-01-10T12:00:00Z",Payment.Method.CASH);
        receipt("UPI-HISTORICAL","180","2026-01-10T13:00:00Z",Payment.Method.UPI);
        receipt("CASH-AFTER","79","2026-01-10T18:30:00Z",Payment.Method.CASH);
        db.flush();
        String bearer=login();
        String dates="?from=2026-01-10&to=2026-01-10";
        mvc.perform(get("/api/reports/cash-receipts"+dates+"&size=1").header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.cashSummary.cashReceived").value(60.25))
            .andExpect(jsonPath("$.cashSummary.receiptCount").value(2))
            .andExpect(jsonPath("$.hasNext").value(true)).andExpect(jsonPath("$.rows[0][0]").value("CASH-LATER"));
        mvc.perform(get("/api/reports/cash-receipts"+dates+"&size=1&page=1").header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.cashSummary.cashReceived").value(60.25))
            .andExpect(jsonPath("$.rows[0][0]").value("CASH-BEGIN"));
        mvc.perform(get("/api/reports/cash-receipts?to=2026-01-12").header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.from").value("2026-01-12"))
            .andExpect(jsonPath("$.rows").isEmpty()).andExpect(jsonPath("$.cashSummary.receiptCount").value(0));
        String csv=mvc.perform(get("/api/reports/cash-receipts/export"+dates).header("Authorization",bearer))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(csv.contains("CASH-BEGIN")&&csv.contains("CASH-LATER"));
        assertFalse(csv.contains("UPI-HISTORICAL")||csv.contains("CASH-BEFORE")||csv.contains("CASH-AFTER"));
    }

    private void receipt(String reference,String amount,String at,Payment.Method method){
        var p=new Payment();p.reference=reference;p.saleId=1L;p.amount=bd(amount);
        p.recordedAt=Instant.parse(at);p.method=method;p.recordedBy="report-fixture";
        db.persist(p);
    }

    @Test void invoiceReportUsesExactIssueTimeAndOriginalAmountsWithLiveBalances() throws Exception {
        Instant saleDate=Instant.parse("2026-01-01T00:00:00Z");
        String issued="2026-01-09T18:30:00.123456Z";
        Product p=new Product();p.name="Lamp";p.sku="RPT-LAMP";p.unitCost=bd("60");p.unitPrice=bd("100");p.taxRate=bd("18");db.persist(p);
        Contact c=new Contact();c.name="Customer";c.kind=Contact.Kind.CUSTOMER;db.persist(c);
        Sale sale=new Sale();sale.reference="INV-SALE";sale.customerId=c.id;sale.productId=p.id;sale.warehouse="MAIN";sale.quantity=2;
        sale.unitPrice=bd("100");sale.unitCost=bd("60");sale.subtotal=bd("200");sale.tax=bd("36");sale.total=bd("236");
        sale.paid=bd("73.25");sale.credited=bd("40.50");sale.postedAt=saleDate;sale.postedBy="admin";db.persist(sale);db.flush();
        sql.update("""
            insert into crm_invoice (sale_id,invoice_number,sale_reference,customer_id,issued_date,due_date,issued_at,issued_by,subtotal,tax,total)
            values (?,?,?,?,?,?,?,?,?,?,?)
            """,sale.id,"INV-00000999",sale.reference,c.id,LocalDate.parse("2026-01-10"),LocalDate.parse("2026-01-25"),
            OffsetDateTime.parse(issued),"admin",bd("200"),bd("36"),bd("236"));
        String token=login();
        String filters="?from=2026-01-10&to=2026-01-10";
        mvc.perform(get("/api/reports/invoices"+filters).header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.rows[0][0]").value("INV-00000999"))
            .andExpect(jsonPath("$.rows[0][1]").value(issued))
            .andExpect(jsonPath("$.rows[0][2]").value("2026-01-25"))
            .andExpect(jsonPath("$.rows[0][4]").value(200)).andExpect(jsonPath("$.rows[0][5]").value(36))
            .andExpect(jsonPath("$.rows[0][6]").value(236)).andExpect(jsonPath("$.rows[0][7]").value(40.5))
            .andExpect(jsonPath("$.rows[0][8]").value(73.25)).andExpect(jsonPath("$.rows[0][9]").value(122.25))
            .andExpect(jsonPath("$.rows[0][10]").value(LocalDate.now(ReportService.BUSINESS_ZONE).isAfter(LocalDate.parse("2026-01-25"))));
        mvc.perform(get("/api/reports/invoices?from=2026-01-09&to=2026-01-09").header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows").isEmpty());
        String csv=export(token,filters,"csv");
        assertTrue(csv.contains(issued));assertTrue(csv.contains("122.25"));assertTrue(csv.contains("INV-00000999"));
        String pdf=export(token,filters,"pdf");
        assertTrue(pdf.startsWith("%PDF-1.4"));assertTrue(pdf.contains(issued));assertTrue(pdf.contains("122.25"));assertTrue(pdf.contains("INV-00000999"));
        byte[] xlsx=exportBytes(token,filters,"xlsx");
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(xlsx))){
            boolean inspected=false;
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
                if("xl/worksheets/report.xml".equals(entry.getName())){
                    String sheet=new String(zip.readAllBytes(),StandardCharsets.UTF_8);
                    assertTrue(sheet.contains(issued));assertTrue(sheet.contains("<v>122.25</v>"));inspected=true;
                }
            }
            assertTrue(inspected);
        }
    }
    private byte[] exportBytes(String token,String filters,String format) throws Exception {
        return mvc.perform(get("/api/reports/invoices/export"+filters+"&format="+format).header("Authorization",token))
            .andExpect(status().isOk()).andExpect(header().string("Content-Disposition","attachment; filename=\"invoices."+format+"\""))
            .andReturn().getResponse().getContentAsByteArray();
    }
    private String export(String token,String filters,String format) throws Exception {
        return new String(exportBytes(token,filters,format),StandardCharsets.UTF_8);
    }
    private String login() throws Exception {
        var result=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username","admin","password","ReportIntegrationTestPassword"))))
            .andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }
    private static BigDecimal bd(String s){return new BigDecimal(s);}
}
