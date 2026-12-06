package com.crmnew.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:notification_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=notifications-test-secret-32-bytes-minimum",
    "crm.admin-password=NotificationIntegrationPassword"
})
@AutoConfigureMockMvc
class NotificationsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void previewsActiveAlertsAndIsolatesReadMarkers() throws Exception {
        mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
        String admin = login("admin", "NotificationIntegrationPassword");
        send(admin, "/api/admin/accounts", Map.of("username", "alert.owner", "role", "BUSINESS_OWNER",
            "password", "NotificationOwnerPassword"));
        send(admin, "/api/admin/accounts", Map.of("username", "alert.seller", "role", "SALES_EXECUTIVE",
            "password", "NotificationSellerPassword"));
        String owner = login("alert.owner", "NotificationOwnerPassword");
        String sales = login("alert.seller", "NotificationSellerPassword");
        mvc.perform(get("/api/notifications").header("Authorization",sales)).andExpect(status().isForbidden());

        JsonNode product = send(admin, "/api/products", Map.of("sku", "LOW-1", "name", "Essential supplies",
            "unitPrice", 100, "unitCost", 60, "taxRate", 0, "reorderLevel", 5, "active", true));
        send(admin, "/api/tasks", Map.of("title", "Follow up with customer",
            "dueDate", LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1).toString()));
        var result = mvc.perform(get("/api/notifications").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.unreadInPreview").value(2))
            .andExpect(jsonPath("$.alerts[0].type").value("LOW_STOCK"))
            .andExpect(jsonPath("$.alerts[1].type").value("OVERDUE_TASK")).andReturn();
        String key = json.readTree(result.getResponse().getContentAsByteArray()).get("alerts").get(0).get("key").asText();
        for (int retry=0;retry<2;retry++) {
            mvc.perform(put("/api/notifications/" + key + "/read").header("Authorization", admin))
                .andExpect(status().isNoContent());
        }
        mvc.perform(get("/api/notifications").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.alerts[0].read").value(true))
            .andExpect(jsonPath("$.unreadInPreview").value(1));
        mvc.perform(get("/api/notifications").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.alerts[0].read").value(false))
            .andExpect(jsonPath("$.unreadInPreview").value(2));

        send(admin, "/api/inventory/movements", Map.of("productId", product.get("id").asLong(),
            "warehouse", "MAIN", "direction", "IN", "quantity", 2, "reference", "ALERT-TEST"));
        mvc.perform(get("/api/notifications").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.alerts[0].read").value(false))
            .andExpect(jsonPath("$.unreadInPreview").value(2));
        mvc.perform(put("/api/notifications/stock-999999-0-0/read").header("Authorization", admin))
            .andExpect(status().isNotFound());
    }

    @Test
    void consolidatedInvoiceAlertUsesAllLinkedSalePayments() throws Exception {
        String admin=login("admin","NotificationIntegrationPassword");
        long customer=send(admin,"/api/customers",Map.of("name","Consolidated alert customer")).get("id").asLong();
        long product=send(admin,"/api/products",Map.of("sku","CONSOLIDATED-NOTIFY","name","Alert invoice item",
            "unitPrice",100,"unitCost",60,"taxRate",0,"reorderLevel",0,"active",true)).get("id").asLong();
        send(admin,"/api/inventory/movements",Map.of("productId",product,"warehouse","MAIN","direction","IN",
            "quantity",3,"reference","NOTIFY-CONS-STOCK"));
        long first=send(admin,"/api/sales",Map.of("reference","NOTIFY-CONS-SALE-1","customerId",customer,
            "productId",product,"warehouse","MAIN","quantity",1)).get("id").asLong();
        long second=send(admin,"/api/sales",Map.of("reference","NOTIFY-CONS-SALE-2","customerId",customer,
            "productId",product,"warehouse","MAIN","quantity",1)).get("id").asLong();
        long invoice=send(admin,"/api/invoices/consolidated",Map.of("saleIds",java.util.List.of(first,second))).get("id").asLong();
        LocalDate yesterday=LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1);
        jdbc.update("update crm_invoice set due_date=? where id=?",yesterday,invoice);
        send(admin,"/api/sales/"+second+"/payments",Map.of("reference","NOTIFY-CONS-PAY-2","amount",100,"method","CASH"));
        String matches="$.alerts[?(@.type == 'OVERDUE_INVOICE')]";
        mvc.perform(get("/api/notifications").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath(matches+".detail").value(org.hamcrest.Matchers.contains("₹100.00 outstanding")));
        send(admin,"/api/sales/"+first+"/payments",Map.of("reference","NOTIFY-CONS-PAY-1","amount",100,"method","CASH"));
        mvc.perform(get("/api/notifications").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath(matches).isEmpty());
    }

    private String login(String username, String password) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", username, "password", password))))
            .andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsByteArray()).get("token").asText();
    }

    private JsonNode send(String bearer, String path, Map<String,?> body) throws Exception {
        var result = mvc.perform(post(path).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body))).andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray());
    }
}
