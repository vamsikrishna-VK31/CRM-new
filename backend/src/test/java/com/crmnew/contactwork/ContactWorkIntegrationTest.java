package com.crmnew.contactwork;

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
    "spring.datasource.url=jdbc:h2:mem:contact_work_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=contact-work-test-secret-32-bytes-minimum",
    "crm.admin-password=ContactWorkIntegrationPassword"
})
@AutoConfigureMockMvc
class ContactWorkIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void scopesNotesAndTagsAndFiltersRealContactsWithPrivateSavedViews() throws Exception {
        mvc.perform(get("/api/customers/views")).andExpect(status().isUnauthorized());
        String admin=login("admin","ContactWorkIntegrationPassword");
        send(admin,"/api/admin/accounts",Map.of("username","contacts.viewer","password","ContactPartnerPassword",
                "role","SALES_EXECUTIVE"),201);
        send(admin,"/api/admin/accounts",Map.of("username","contacts.inventory","password","InventoryPartnerPassword",
                "role","INVENTORY_MANAGER"),201);
        String sales=login("contacts.viewer","ContactPartnerPassword");
        String inventory=login("contacts.inventory","InventoryPartnerPassword");
        mvc.perform(get("/api/customers/filtered").header("Authorization",inventory)).andExpect(status().isForbidden());

        long customer=send(admin,"/api/customers",Map.of("name","Cooper 100%","company","Cooper","segment","Wholesale"),201).get("id").asLong();
        send(admin,"/api/customers",Map.of("name","Cooper 1000","segment","Wholesale"),201);
        long lead=send(admin,"/api/leads",Map.of("name","Cooper Prospect","stage","QUALIFIED"),201).get("id").asLong();
        String base="/api/customers/"+customer;
        send(admin,base+"/communications",Map.of("channel","CALL","body","Customer asked for an updated quote"),201);
        send(sales,base+"/communications",Map.of("channel","EMAIL","body","Discussed preferences"),201);
        mvc.perform(get(base+"/communications").param("size","1").header("Authorization",sales))
            .andExpect(status().isOk()).andExpect(jsonPath("$.entries.length()").value(1))
            .andExpect(jsonPath("$.entries[0].recordedBy").value("contacts.viewer")).andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get("/api/leads/"+customer+"/communications").header("Authorization",sales))
            .andExpect(status().isNotFound());
        send(admin,base+"/tags",Map.of("tag"," VIP   Buyer "),200);
        send(sales,base+"/tags",Map.of("tag","vip buyer"),200);
        mvc.perform(get(base+"/tags").header("Authorization",sales)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0]").value("vip buyer"));

        mvc.perform(get("/api/customers/filtered").param("query","100%").param("tag","VIP BUYER")
                .param("segment","wholesale").header("Authorization",sales)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.content[0].id").value(customer));
        mvc.perform(get("/api/customers/filtered").param("query","100%").header("Authorization",sales))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/leads/filtered").param("stage","QUALIFIED").header("Authorization",sales))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(lead));
        mvc.perform(get("/api/customers/filtered").param("stage","QUALIFIED").header("Authorization",sales))
            .andExpect(status().isBadRequest());
        long view=send(admin,"/api/customers/views",Map.of("name","My Wholesale","tag","vip buyer","segment","wholesale"),201).get("id").asLong();
        send(admin,"/api/customers/views",Map.of("name","my wholesale","query","Cooper"),409);
        mvc.perform(get("/api/customers/views").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].filter.tag").value("vip buyer"));
        mvc.perform(get("/api/customers/views").header("Authorization",sales)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(delete("/api/customers/views/"+view).header("Authorization",sales)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/customers/views/"+view).header("Authorization",admin)).andExpect(status().isNoContent());
        mvc.perform(delete(base+"/tags/{tag}","vip buyer").header("Authorization",sales)).andExpect(status().isNoContent());
        mvc.perform(get(base+"/tags").header("Authorization",sales)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(delete("/api/customers/"+customer).header("Authorization",admin)).andExpect(status().isNoContent());
        mvc.perform(get(base+"/communications").header("Authorization",sales)).andExpect(status().isNotFound());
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
