package com.crmnew.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:workflow_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.workflow.enabled=false",
    "crm.jwt-secret=workflow-test-secret-32-bytes-minimum",
    "crm.admin-password=WorkflowIntegrationPassword"
})
@AutoConfigureMockMvc
class WorkflowRemindersIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired WorkflowReminders reminders;
    @Autowired WorkflowAlertRepository saved;
    @Autowired JdbcTemplate jdbc;

    @Test void materializesOneOccurrenceAndNeverInventsAnOldCustomerDate() throws Exception {
        var auth=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
          .content(json.writeValueAsString(Map.of("username","admin","password","WorkflowIntegrationPassword"))))
          .andExpect(status().isOk()).andReturn();
        String token="Bearer "+json.readTree(auth.getResponse().getContentAsByteArray()).get("token").asText();
        LocalDate now=LocalDate.now(WorkflowReminders.BUSINESS_ZONE);
        var customer=create(token,"/api/customers",Map.of("name","Recently entered customer"));
        assertNotNull(customer.get("createdAt"));
        assertNull(customer.get("createdBy"));
        var old=create(token,"/api/customers",Map.of("name","Historical customer without date"));
        jdbc.update("update crm_contact set created_at=null,created_by=null where id=?",old.get("id").asLong());
        create(token,"/api/leads",Map.of("name","Open prospect","followUp",now.toString()));
        create(token,"/api/leads",Map.of("name","Won prospect","followUp",now.toString(),"stage","WON"));
        var task=create(token,"/api/tasks",Map.of("title","Review owner dashboard","dueDate",now.toString()));
        var product=create(token,"/api/products",Map.of("name","Workflow SKU","sku","WORKFLOW-1","unitPrice",100,"unitCost",50,
            "taxRate",0,"reorderLevel",1,"active",true));
        create(token,"/api/orders",Map.of("customerId",customer.get("id").asLong(),"warehouse","MAIN",
            "lines",List.of(Map.of("productId",product.get("id").asLong(),"quantity",2))));
        Instant stamp=Instant.now();

        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->reminders.scan(stamp));var b=pool.submit(()->reminders.scan(stamp));
            assertEquals(4, a.get(20,TimeUnit.SECONDS)+b.get(20,TimeUnit.SECONDS));
        }
        assertEquals(0,reminders.scan(stamp));
        assertEquals(4,saved.count());
        assertTrue(saved.findAll().stream().allMatch(row->"SYSTEM".equals(row.processedBy)&&"admin".equals(row.sourceActor)));
        var inbox=mvc.perform(get("/api/notifications").header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.alerts.length()").value(5)).andReturn();
        String body=inbox.getResponse().getContentAsString();
        assertFalse(body.contains("Historical customer"));
        assertFalse(body.contains("Won prospect"));
        JsonNode rows=json.readTree(body).get("alerts");
        assertEquals(List.of("LOW_STOCK","TASK_DUE","LEAD_FOLLOWUP","NEW_CUSTOMER","NEW_ORDER"),
            java.util.stream.StreamSupport.stream(rows.spliterator(),false).map(row->row.get("type").asText()).toList());
        String key=rows.get(3).get("key").asText();
        mvc.perform(put("/api/notifications/"+key+"/read").header("Authorization",token)).andExpect(status().isNoContent());
        mvc.perform(patch("/api/tasks/"+task.get("id").asLong()+"/status").header("Authorization",token)
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("version",task.get("version").asLong(),"completed",true))))
            .andExpect(status().isOk());
        mvc.perform(get("/api/notifications").header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.alerts.length()").value(4)).andExpect(jsonPath("$.alerts[2].read").value(true));
        assertEquals(4,saved.count()); // Completion removes it from the inbox but retains processing evidence.
    }

    private JsonNode create(String token,String path,Object payload) throws Exception {
        var r=mvc.perform(post(path).header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(payload))).andExpect(status().isCreated()).andReturn();
        return json.readTree(r.getResponse().getContentAsByteArray());
    }
}
