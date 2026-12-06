package com.crmnew.security;

import com.fasterxml.jackson.databind.ObjectMapper;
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
    "spring.datasource.url=jdbc:h2:mem:access_tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=access-tests-secret-32-bytes-and-more",
    "crm.admin-password=IntegrationBootstrap123"
})
@AutoConfigureMockMvc
class AccessIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void authenticatesLimitsRoleAndRevokesOldTokenWhenAccountChanges() throws Exception {
        mvc.perform(get("/api/admin/accounts")).andExpect(status().isUnauthorized());
        String admin = token("admin", "IntegrationBootstrap123");
        var created = mvc.perform(post("/api/admin/accounts").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "username", "staff.sales", "password", "IntegrationEmployee123", "role", "SALES_EXECUTIVE"))))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.passwordHash").doesNotExist()).andReturn();
        var record = json.readTree(created.getResponse().getContentAsByteArray());
        String employee = token("staff.sales", "IntegrationEmployee123");
        mvc.perform(get("/api/leads").header("Authorization", employee)).andExpect(status().isOk());
        mvc.perform(get("/api/expenses").header("Authorization", employee)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/accounts").header("Authorization", employee)).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/accounts/" + record.get("id").asLong()).header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "version", record.get("version").asLong(), "role", "SALES_EXECUTIVE", "enabled", false))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get("/api/leads").header("Authorization", employee)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/accounts/audit").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].action").value("ACCOUNT_ACCESS_CHANGED"))
            .andExpect(jsonPath("$.content[0].subject").value("staff.sales"));
    }

    private String token(String username, String password) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", username, "password", password))))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsByteArray()).get("token").asText();
    }
}
