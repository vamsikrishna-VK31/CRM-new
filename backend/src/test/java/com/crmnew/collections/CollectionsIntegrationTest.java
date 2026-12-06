package com.crmnew.collections;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:collections;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "crm.jwt-secret=collections-test-key-do-not-deploy-32-bytes",
        "crm.admin-password=CollectionsTestsPassword"
})
@AutoConfigureMockMvc
@Transactional
class CollectionsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    @Test void rejectsUnauthenticatedAndSalesOnlyAccess() throws Exception {
        mvc.perform(get("/api/collections")).andExpect(status().isUnauthorized());
        String admin = login("admin", "CollectionsTestsPassword");
        mvc.perform(post("/api/admin/accounts").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"username":"only-sales","password":"ValidTestPass1234","role":"SALES_EXECUTIVE"}
                    """)).andExpect(status().isCreated());
        String sales = login("only-sales", "ValidTestPass1234");
        mvc.perform(get("/api/collections").header("Authorization", sales)).andExpect(status().isForbidden());
    }

    @Test void filtersAgesBatchedBalancesAndVersionsFollowups() throws Exception {
        String token = login("admin", "CollectionsTestsPassword");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        insertInvoice(701L, today.minusDays(37), 20, 15);
        insertInvoice(702L, today.plusDays(1), 0, 0);
        insertInvoice(703L, today.minusDays(3), 30, 70);
        mvc.perform(get("/api/collections?size=1").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.rows[0].invoiceId").value(701))
                .andExpect(jsonPath("$.rows[0].ageBucket").value("DAYS_31_60"))
                .andExpect(jsonPath("$.rows[0].credited").value(15))
                .andExpect(jsonPath("$.rows[0].outstanding").value(65))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/collections?filter=OVERDUE").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(1));
        mvc.perform(put("/api/collections/703/follow-up").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CONTACTED\"}"))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/collections/701/follow-up").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"OPEN\",\"assignee\":\"missing-user\"}"))
                .andExpect(status().isBadRequest());
        String update = """
                {"assignee":"admin","nextActionDate":"%s","status":"CONTACTED","note":"Callback requested"}
                """.formatted(today);
        var saved = mvc.perform(put("/api/collections/701/follow-up").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isOk()).andExpect(jsonPath("$.assignee").value("admin"))
                .andExpect(jsonPath("$.note").value("Callback requested")).andReturn();
        long version = body(saved).path("version").asLong();
        mvc.perform(get("/api/collections?filter=ACTION_DUE").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].followUp.status").value("CONTACTED"));
        mvc.perform(put("/api/collections/701/follow-up").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DISPUTED\"}"))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/collections/701/follow-up").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DISPUTED\",\"version\":" + version + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISPUTED"));
    }

    private void insertInvoice(long id, LocalDate dueDate, int paid, int credited) {
        jdbc.update("insert into crm_contact(id,name,kind) values (?,?,?)", id, "Customer " + id, "CUSTOMER");
        jdbc.update("""
            insert into crm_product(id,sku,name,unit_price,unit_cost,tax_rate,reorder_level,active,tracking_mode)
            values (?,?,?,100,25,0,0,true,'NONE')
            """, id, "SKU-" + id, "Product " + id);
        jdbc.update("""
            insert into crm_sale(id,reference,customer_id,product_id,warehouse,quantity,
                 unit_price,unit_cost,subtotal,tax,total,paid,credited,posted_at,posted_by)
            values (?,?,?,?,'MAIN',1,100,25,100,0,100,?,?,?,'admin')
            """, id, "SALE-" + id, id, id, paid, credited, OffsetDateTime.now().minusMonths(5));
        jdbc.update("""
            insert into crm_invoice(id,invoice_number,sale_id,customer_id,sale_reference,issued_date,due_date,
                   issued_at,issued_by,subtotal,tax,total)
            values (?,?,?,?,?,?,?,?,'admin',100,0,100)
            """, id, "INV-" + id, id, id, "SALE-" + id, dueDate.minusMonths(3), dueDate, OffsetDateTime.now().minusMonths(5));
    }

    private String login(String username, String password) throws Exception {
        JsonNode response = body(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(java.util.Map.of("username", username, "password", password))))
                .andExpect(status().isOk()).andReturn());
        return "Bearer " + response.path("token").asText();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }
}
