package com.crmnew.pipeline;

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
    "spring.datasource.url=jdbc:h2:mem:pipeline_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=pipeline-test-secret-enough-bytes-only",
    "crm.admin-password=PipelineIntegrationPassword"
})
@AutoConfigureMockMvc
class LeadBoardIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void countsCappedLanesMovesLeadAndRejectsStaleOrCustomerWrites() throws Exception {
        mvc.perform(get("/api/leads/board")).andExpect(status().isUnauthorized());
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", "admin", "password", "PipelineIntegrationPassword"))))
            .andExpect(status().isOk()).andReturn();
        String bearer = "Bearer " + json.readTree(login.getResponse().getContentAsByteArray()).get("token").asText();
        create(bearer, "leads", "Older lead");
        var lead = create(bearer, "leads", "Current lead");
        var customer = create(bearer, "customers", "Ignored customer");
        mvc.perform(get("/api/leads/board?pageSize=1").header("Authorization", bearer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.lanes.length()").value(7))
            .andExpect(jsonPath("$.lanes[0].stage").value("NEW"))
            .andExpect(jsonPath("$.lanes[0].total").value(2))
            .andExpect(jsonPath("$.lanes[0].records.length()").value(1))
            .andExpect(jsonPath("$.lanes[0].records[0].name").value("Current lead"));
        mvc.perform(get("/api/leads/board?pageSize=100").header("Authorization", bearer))
            .andExpect(status().isBadRequest());

        String newStage = json.writeValueAsString(Map.of("stage", "QUALIFIED", "version", lead.get("version").asLong()));
        String moveLead = "/api/leads/" + lead.get("id").asLong() + "/stage";
        mvc.perform(patch(moveLead).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(newStage))
            .andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("QUALIFIED"));
        mvc.perform(patch(moveLead).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(newStage))
            .andExpect(status().isConflict());
        mvc.perform(patch("/api/leads/" + customer.get("id").asLong() + "/stage")
            .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(newStage))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/leads/board").header("Authorization", bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.lanes[0].total").value(1))
            .andExpect(jsonPath("$.lanes[2].records[0].name").value("Current lead"));
    }

    private com.fasterxml.jackson.databind.JsonNode create(String bearer, String kind, String name) throws Exception {
        var result = mvc.perform(post("/api/" + kind).header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("name", name))))
            .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray());
    }
}
