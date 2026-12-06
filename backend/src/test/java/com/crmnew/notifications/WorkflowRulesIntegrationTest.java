package com.crmnew.notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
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

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:workflow_rules_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.workflow.enabled=false",
    "crm.jwt-secret=workflow-test-secret-32-bytes-minimum",
    "crm.admin-password=WorkflowIntegrationPassword"
})
@AutoConfigureMockMvc
class WorkflowRulesIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired WorkflowReminders reminders;
    @Autowired WorkflowAlertRepository alerts;

    @Test void enforcesRoleAndVersionAndOnlyMaterializesEarlyOpenReminders() throws Exception {
        String admin=login("admin","WorkflowIntegrationPassword");
        create(admin,"/api/admin/accounts",Map.of("username","workflow.manager","password","ManagerWorkflowPassword","role","MANAGER"));
        create(admin,"/api/admin/accounts",Map.of("username","workflow.owner","password","OwnerWorkflowPassword","role","BUSINESS_OWNER"));
        String manager=login("workflow.manager","ManagerWorkflowPassword"), owner=login("workflow.owner","OwnerWorkflowPassword");
        String rules="/api/notifications/rules";
        mvc.perform(get(rules).header("Authorization",manager)).andExpect(status().isForbidden());
        mvc.perform(get(rules).header("Authorization",owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].advanceDays").value(0)).andExpect(jsonPath("$[0].revision").value(0));
        change(manager,"TASK_DUE",true,2,0,403);
        change(owner,"NEW_ORDER",true,2,0,400);
        change(owner,"LEAD_FOLLOWUP",true,15,0,400);
        change(owner,"TASK_DUE",true,2,0,200);
        change(admin,"TASK_DUE",false,0,0,409);
        change(owner,"NEW_CUSTOMER",false,0,0,200);

        Instant time=Instant.now();
        LocalDate today=time.atZone(WorkflowReminders.BUSINESS_ZONE).toLocalDate();
        create(admin,"/api/tasks",Map.of("title","Early task fixture","dueDate",today.plusDays(2).toString()));
        create(admin,"/api/tasks",Map.of("title","Later task fixture","dueDate",today.plusDays(3).toString()));
        create(admin,"/api/customers",Map.of("name","Hidden new customer fixture"));
        assertEquals(1,reminders.scan(Instant.now()));
        assertEquals(0,reminders.scan(Instant.now()));
        mvc.perform(get("/api/notifications").header("Authorization",manager)).andExpect(status().isOk())
            .andExpect(jsonPath("$.alerts.length()").value(1))
            .andExpect(jsonPath("$.alerts[0].dueDate").value(today.plusDays(2).toString()));

        change(owner,"TASK_DUE",false,2,1,200);
        mvc.perform(get("/api/notifications").header("Authorization",manager)).andExpect(status().isOk())
            .andExpect(jsonPath("$.alerts.length()").value(0));
        assertEquals(1,alerts.count());
        change(owner,"TASK_DUE",true,2,2,200);
        assertEquals(0,reminders.scan(Instant.now()));
        assertEquals(1,alerts.count());
    }

    private String login(String username,String password) throws Exception {
        var response=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username",username,"password",password))))
            .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer "+json.readTree(response.getContentAsByteArray()).get("token").asText();
    }

    private void create(String token,String path,Object data) throws Exception {
        mvc.perform(post(path).header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(data))).andExpect(status().isCreated());
    }

    private void change(String token,String type,boolean enabled,int days,int revision,int expected) throws Exception {
        mvc.perform(put("/api/notifications/rules/"+type).header("Authorization",token).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("enabled",enabled,"advanceDays",days,"revision",revision))))
            .andExpect(status().is(expected));
    }
}
