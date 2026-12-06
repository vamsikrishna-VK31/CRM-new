package com.crmnew.budgets;

import com.fasterxml.jackson.databind.JsonNode;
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

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:budget_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=budgets-test-secret-32-bytes-minimum",
    "crm.admin-password=BudgetIntegrationPassword"
})
@AutoConfigureMockMvc
class BudgetIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void calendarMonthExactDecimalsAndRoleBoundaries() throws Exception {
        mvc.perform(get("/api/budgets")).andExpect(status().isUnauthorized());
        String admin=login("admin","BudgetIntegrationPassword");
        send(admin,"/api/admin/accounts",Map.of("username","budgets.sales","password","BudgetSalesPassword",
                "role","SALES_EXECUTIVE"),201);
        String sales=login("budgets.sales","BudgetSalesPassword");
        mvc.perform(get("/api/budgets").header("Authorization",sales)).andExpect(status().isForbidden());
        mvc.perform(get("/api/budgets?month=2025-13").header("Authorization",admin)).andExpect(status().isBadRequest());
        JsonNode plan=send(admin,"/api/budgets",Map.of("month","2025-07","category","RENT","amount","100.30"),201);
        send(admin,"/api/budgets",Map.of("month","2025-07","category","RENT","amount","50.00"),409);
        send(admin,"/api/budgets",Map.of("month","2025-07","category","OFFICE","amount","-1.00"),400);
        send(admin,"/api/budgets",Map.of("month","2025-07","category","OFFICE","amount","1.001"),400);
        send(admin,"/api/budgets",Map.of("month","2025-08","category","OFFICE","amount","99999999999999999.99"),201);
        expense(admin,"R1","RENT","2025-07-01","100.20");
        expense(admin,"R2","RENT","2025-07-31","0.20");
        expense(admin,"T1","TRAVEL","2025-07-15","20.00");
        expense(admin,"R3","RENT","2025-08-01","50.00");

        mvc.perform(get("/api/budgets?month=2025-07").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.rows[3].category").value("RENT"))
            .andExpect(jsonPath("$.rows[3].remaining").value("-0.10"))
            .andExpect(jsonPath("$.rows[4].category").value("TRAVEL"))
            .andExpect(jsonPath("$.rows[4].amount").doesNotExist())
            .andExpect(jsonPath("$.rows[4].actual").value("20.00"))
            .andExpect(jsonPath("$.totals.actual").value("120.40"))
            .andExpect(jsonPath("$.totals.remaining").value("-20.10"));
        mvc.perform(get("/api/budgets?month=2025-08").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.rows[0].amount").value("99999999999999999.99"))
            .andExpect(jsonPath("$.totals.remaining").value("99999999999999949.99"));

        String endpoint="/api/budgets/"+plan.get("id").asLong();
        String updated=json.writeValueAsString(Map.of("version",plan.get("version").asLong(),"amount","200.00"));
        mvc.perform(put(endpoint).header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(updated))
            .andExpect(status().isOk()).andExpect(jsonPath("$.amount").value("200.00"));
        mvc.perform(put(endpoint).header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(updated))
            .andExpect(status().isConflict());
    }

    private void expense(String bearer,String reference,String category,String date,String amount) throws Exception {
        send(bearer,"/api/expenses",Map.of("reference",reference,"category",category,"expenseDate",date,
                "amount",amount,"description","Booked expense"),201);
    }

    private String login(String username,String password) throws Exception {
        var r=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username",username,"password",password))))
            .andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(r.getResponse().getContentAsByteArray()).get("token").asText();
    }

    private JsonNode send(String bearer,String endpoint,Map<String,?> payload,int expected) throws Exception {
        var r=mvc.perform(post(endpoint).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(payload))).andExpect(status().is(expected)).andReturn();
        return json.readTree(r.getResponse().getContentAsByteArray());
    }
}
