package com.crmnew.relationships;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:relationship_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=relationships-test-secret-32-bytes-minimum",
    "crm.admin-password=RelationshipIntegrationPassword"
})
@AutoConfigureMockMvc
class RelationshipIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void conversionPreservesHistoryAndTimelineIncludesOnlySelectedCustomer() throws Exception {
        mvc.perform(get("/api/customers/1/timeline")).andExpect(status().isUnauthorized());
        String bearer = login();
        JsonNode lead = postRecord(bearer, "/api/leads", Map.of("name", "Pilot lead", "email", "pilot@example.test",
                "notes","Preserved lead note","stage","QUALIFIED"), 201);
        long leadId=lead.get("id").asLong(), version=lead.get("version").asLong();
        JsonNode other = postRecord(bearer, "/api/customers", Map.of("name","Existing same-email customer",
                "email","pilot@example.test"), 201);
        String convert = "/api/leads/" + leadId + "/convert";
        postRecord(bearer, convert, Map.of("version", version+1), 409);
        var created = postRecord(bearer, convert, Map.of("version", version), 201);
        long customer = created.get("customerId").asLong();
        var retry = postRecord(bearer, convert, Map.of("version", version), 200);
        assertEquals(customer,retry.get("customerId").asLong());
        mvc.perform(get("/api/leads/"+leadId).header("Authorization",bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("WON")).andExpect(jsonPath("$.notes").value("Preserved lead note"));
        mvc.perform(get("/api/customers/"+customer).header("Authorization",bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Pilot lead")).andExpect(jsonPath("$.notes").doesNotExist());
        mvc.perform(delete("/api/leads/"+leadId).header("Authorization",bearer)).andExpect(status().isConflict());
        mvc.perform(delete("/api/customers/"+customer).header("Authorization",bearer)).andExpect(status().isConflict());

        long product=postRecord(bearer, "/api/products", Map.of("sku","REL-1","name","Pipeline kit","unitPrice",120,
            "unitCost",50,"taxRate",0,"reorderLevel",0,"active",true), 201).get("id").asLong();
        postRecord(bearer, "/api/inventory/movements", Map.of("productId",product,"warehouse","MAIN","quantity",5,
                "reference","REL-IN","direction","IN"), 201);
        long sold = postRecord(bearer, "/api/sales", Map.of("reference","REL-SALE","customerId",customer,
                "productId",product,"warehouse","MAIN","quantity",2),201).get("id").asLong();
        for(String method: java.util.List.of("BANK_TRANSFER","UPI","CREDIT_CARD")){
            postRecord(bearer, "/api/sales/"+sold+"/payments", Map.of("reference","REL-PAY","amount",40,"method",method), 400);
        }
        long receipt=postRecord(bearer, "/api/sales/"+sold+"/payments",
                Map.of("reference","REL-PAY","amount",40,"method","CASH"), 201).get("id").asLong();
        String pdf="/api/payments/"+receipt+"/receipt";
        mvc.perform(get(pdf)).andExpect(status().isUnauthorized());
        mvc.perform(get(pdf).header("Authorization",bearer)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")))
            .andExpect(header().string("Content-Disposition","attachment; filename=\"cash-receipt-"+receipt+".pdf\""))
            .andExpect(content().contentType(MediaType.APPLICATION_PDF))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("INR 40.00")));
        mvc.perform(get("/api/payments/9223372036854775807/receipt").header("Authorization",bearer))
            .andExpect(status().isNotFound());
        postRecord(bearer, "/api/sales", Map.of("reference","REL-OTHER","customerId",other.get("id").asLong(),
                "productId",product,"warehouse","MAIN","quantity",1),201);
        postRecord(bearer,"/api/sales-returns",Map.of("saleId",sold,"reference","REL-CREDIT","quantity",1,"reason","Return to stock"),201);
        String timeline="/api/customers/"+customer+"/timeline";
        mvc.perform(get(timeline+"?size=1").header("Authorization",bearer)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.entries.length()").value(1)).andExpect(jsonPath("$.hasNext").value(true))
            .andExpect(jsonPath("$.entries[0].type").value("CREDIT")).andExpect(jsonPath("$.entries[0].amount").value(-120));
        mvc.perform(get(timeline+"?size=1&page=1").header("Authorization",bearer)).andExpect(status().isOk())
            .andExpect(jsonPath("$.entries[0].type").value("PAYMENT")).andExpect(jsonPath("$.entries[0].amount").value(40));
        mvc.perform(get(timeline+"?size=1&page=2").header("Authorization",bearer)).andExpect(status().isOk())
            .andExpect(jsonPath("$.entries[0].reference").value("REL-SALE")).andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/customers/"+other.get("id").asLong()+"/timeline").header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.entries.length()").value(1))
            .andExpect(jsonPath("$.entries[0].reference").value("REL-OTHER"));
        mvc.perform(get("/api/customers/"+leadId+"/timeline").header("Authorization",bearer))
            .andExpect(status().isNotFound());
    }

    private String login() throws Exception {
        var result=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username","admin","password","RelationshipIntegrationPassword"))))
            .andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(result.getResponse().getContentAsByteArray()).get("token").asText();
    }

    private JsonNode postRecord(String bearer, String url, Map<String,?> payload, int code) throws Exception {
        var result=mvc.perform(post(url).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(payload))).andExpect(status().is(code)).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray());
    }
}
