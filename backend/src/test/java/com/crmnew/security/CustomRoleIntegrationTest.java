package com.crmnew.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:custom_role_tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=validate",
    "spring.flyway.enabled=true",
    "crm.jwt-secret=integration-custom-role-secret-over-32-chars",
    "crm.admin-password=IntegrationBootstrap123"
})
@AutoConfigureMockMvc
class CustomRoleIntegrationTest {
    private static final String CUSTOM = "/api/admin/custom-roles";
    private static final String ACCOUNTS = "/api/admin/accounts";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void grantsAreLiveAndAccountAssignmentChangesRequireNewSession() throws Exception {
        String admin = token("admin", "IntegrationBootstrap123");
        mvc.perform(get(CUSTOM + "/options").header("Authorization", admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].readTemplates").isArray());

        var role = body(send(post(CUSTOM), admin, Map.of("name","Lead observer", "baseRole","SALES_EXECUTIVE",
            "permissions",Map.of("LEADS","READ"))).andExpect(status().isCreated()));
        long id = role.get("id").asLong();
        var account = body(send(post(ACCOUNTS), admin, account("custom.observer","SALES_EXECUTIVE",id)).andExpect(status().isCreated()));
        var login = login("custom.observer","IntegrationEmployee123");
        String observer = "Bearer " + login.get("token").asText();
        org.assertj.core.api.Assertions.assertThat(login.at("/customRole/permissions/LEADS").asText()).isEqualTo("READ");
        allow("/api/leads", observer);
        allow("/api/leads/board", observer);
        allow("/api/auth/authenticator", observer);
        blocked("/api/leads/unregistered-intent", observer);
        blocked("/api/customers", observer);
        blocked("/api/search?q=audit", observer);
        blocked("/api/admin/custom-roles", observer);
        send(post("/api/leads"), observer, Map.of("name","Sample lead")).andExpect(status().isForbidden());

        var revised = body(send(put(CUSTOM+"/"+id), admin, change(role,"Lead observer",true,Map.of("CUSTOMERS","WRITE")))
            .andExpect(status().isOk()));
        blocked("/api/leads", observer);
        allow("/api/customers", observer);
        blocked("/api/customers/1/timeline", observer);
        send(post("/api/customers"), observer, Map.of("name","Sample customer")).andExpect(status().isCreated());
        send(put(CUSTOM+"/"+id), admin, change(role,"Lead observer",true,Map.of("LEADS","READ")))
            .andExpect(status().isConflict());

        var disabled = body(send(put(CUSTOM+"/"+id), admin, change(revised,"Lead observer",false,Map.of("CUSTOMERS","WRITE")))
            .andExpect(status().isOk()));
        blocked("/api/customers", observer);
        allow("/api/auth/authenticator", observer);
        send(post(ACCOUNTS), admin, account("new.observer","SALES_EXECUTIVE",id)).andExpect(status().isBadRequest());
        send(put(CUSTOM+"/"+id), admin, change(disabled,"Lead observer",true,Map.of("CUSTOMERS","WRITE"))).andExpect(status().isOk());
        allow("/api/customers", observer);

        long accountId = account.get("id").asLong();
        send(put(ACCOUNTS+"/"+accountId), admin, Map.of("version",account.get("version").asLong(), "role","SALES_EXECUTIVE","enabled",true))
            .andExpect(status().isOk()).andExpect(jsonPath("$.customRoleId").value(id)); // legacy client cannot promote
        send(put(ACCOUNTS+"/"+accountId), admin, Map.of("version",account.get("version").asLong(), "role","SALES_EXECUTIVE",
            "enabled",true,"clearCustomRole",true)).andExpect(status().isOk());
        mvc.perform(get("/api/customers").header("Authorization",observer)).andExpect(status().isUnauthorized());
        String builtIn = token("custom.observer","IntegrationEmployee123");
        allow("/api/leads", builtIn);
    }

    @Test void permissionsNeverAddAccessBeyondTemplateOrViaReportsAndAlternatePaths() throws Exception {
        String admin = token("admin", "IntegrationBootstrap123");
        send(post(CUSTOM), admin, Map.of("name","Power role","baseRole","SUPER_ADMIN","permissions",Map.of()))
            .andExpect(status().isBadRequest());
        send(post(CUSTOM), admin, Map.of("name","Bad role","baseRole","SALES_EXECUTIVE","permissions",Map.of("PAYMENTS","READ")))
            .andExpect(status().isBadRequest());
        var salesRole = body(send(post(CUSTOM), admin, Map.of("name","Sales writer","baseRole","SALES_EXECUTIVE",
            "permissions",Map.of("ORDERS","WRITE","LEADS","WRITE"))).andExpect(status().isCreated()));
        long salesRoleId = salesRole.get("id").asLong();
        send(post(ACCOUNTS), admin, account("wrong.template","BUSINESS_OWNER",salesRoleId)).andExpect(status().isBadRequest());
        send(post(ACCOUNTS), admin, account("custom.writer","SALES_EXECUTIVE",salesRoleId)).andExpect(status().isCreated());
        String writer = token("custom.writer","IntegrationEmployee123");
        send(post("/api/orders/1/approve"),writer,Map.of()).andExpect(status().isForbidden());
        send(post("/api/leads/1/convert"),writer,Map.of()).andExpect(status().isForbidden());

        var finance = body(send(post(CUSTOM), admin, Map.of("name","Cash report reader","baseRole","BUSINESS_OWNER",
            "permissions",Map.of("REPORTS","READ","PAYMENTS","READ","NOTIFICATIONS","WRITE","ORDERS","WRITE")))
            .andExpect(status().isCreated()));
        send(post(ACCOUNTS), admin, account("custom.reporter","BUSINESS_OWNER",finance.get("id").asLong()))
            .andExpect(status().isCreated());
        String reader = token("custom.reporter","IntegrationEmployee123");
        allow("/api/reports/cash-receipts", reader);
        allow("/api/reports/cash-receipts/export?format=csv", reader);
        blocked("/api/reports/customers", reader);
        blocked("/api/reports/invoices/export?format=csv", reader);
        blocked("/api/notifications/rules", reader);
        blocked("/api/notifications/rules/custom", reader);
        blocked("/api/orders/approval-policy", reader);
        send(put("/api/orders/approval-policy"),reader,Map.of()).andExpect(status().isForbidden());
        send(post("/api/sales/1/payments"),reader,Map.of()).andExpect(status().isForbidden());

        var empty = body(send(post(CUSTOM), admin, Map.of("name","Empty role","baseRole","BUSINESS_OWNER","permissions",Map.of()))
            .andExpect(status().isCreated()));
        send(post(ACCOUNTS), admin, account("custom.empty","BUSINESS_OWNER",empty.get("id").asLong())).andExpect(status().isCreated());
        String minimal = token("custom.empty","IntegrationEmployee123");
        blocked("/api/dashboard/overview", minimal);
        blocked("/api/notifications", minimal);
        allow("/api/auth/write-restrictions", minimal);
    }

    private void allow(String path, String token) throws Exception {
        mvc.perform(get(path).header("Authorization",token)).andExpect(status().isOk());
    }
    private void blocked(String path, String token) throws Exception {
        mvc.perform(get(path).header("Authorization",token)).andExpect(status().isForbidden());
    }
    private static Map<String,Object> account(String username, String role, long customRoleId) {
        return Map.of("username",username,"password","IntegrationEmployee123","role",role,"customRoleId",customRoleId);
    }
    private static Map<String,Object> change(JsonNode role, String name, boolean enabled, Map<String,String> grants) {
        return Map.of("version",role.get("version").asLong(),"name",name,"enabled",enabled,"permissions",grants);
    }
    private String token(String username, String password) throws Exception { return "Bearer "+login(username,password).get("token").asText(); }
    private JsonNode login(String username, String password) throws Exception {
        return body(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username",username,"password",password)))).andExpect(status().isOk()));
    }
    private ResultActions send(MockHttpServletRequestBuilder request, String token, Object body) throws Exception {
        return mvc.perform(request.header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(body)));
    }
    private JsonNode body(ResultActions response) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsByteArray());
    }
}
