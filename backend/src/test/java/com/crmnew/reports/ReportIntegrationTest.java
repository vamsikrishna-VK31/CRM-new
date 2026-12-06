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
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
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

    private String login() throws Exception {
        var result=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username","admin","password","ReportIntegrationTestPassword"))))
            .andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }
    private static BigDecimal bd(String s){return new BigDecimal(s);}
}
