package com.crmnew.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:custom_workflow_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.workflow.enabled=false",
    "crm.jwt-secret=custom-workflow-secret-32-bytes-minimum",
    "crm.admin-password=CustomWorkflowTestPassword"
})
@AutoConfigureMockMvc
class CustomWorkflowIntegrationTest {
    static final String PATH="/api/notifications/rules/custom";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CustomWorkflowEngine engine;

    @Test void restrictsManagementAndKeepsVersionedRunHistoryWithoutBackfillOrDuplicateAcrossScanners() throws Exception {
        var admin=login("admin","CustomWorkflowTestPassword");
        send(post("/api/admin/accounts"),admin,Map.of("username","builder.manager","password","BuilderManagerPassword","role","MANAGER"),201);
        var manager=login("builder.manager","BuilderManagerPassword");
        mvc.perform(get(PATH).header("Authorization",manager)).andExpect(status().isForbidden());
        var draft=rule("Rated customer watch","NEW_CUSTOMER","MIN_RATING","4",0);
        request(post(PATH),manager,draft).andExpect(status().isForbidden());
        send(post(PATH),admin,rule("Invalid","TASK_DUE","MIN_RATING","4",0),400);
        send(post(PATH),admin,rule("Invalid","NEW_CUSTOMER","MIN_RATING","4",1),400);
        send(post(PATH),admin,rule("Invalid\nname","NEW_CUSTOMER","ANY",null,0),400);
        customer(admin,"Older rated customer",5);
        var rule=send(post(PATH),admin,draft,201);
        assertThat(rule.get("revision").asLong()).isZero();
        long id=rule.get("id").asLong();
        customer(admin,"Not a match",3);
        long matched=customer(admin,"Matched customer",4);
        Instant now=Instant.now();

        try(var executor=Executors.newFixedThreadPool(2)) {
            var latch=new CountDownLatch(1);
            var one=executor.submit(()->{latch.await();return engine.scan(now);});
            var two=executor.submit(()->{latch.await();return engine.scan(now);});
            latch.countDown();
            assertThat(one.get(15,TimeUnit.SECONDS)+two.get(15,TimeUnit.SECONDS)).isEqualTo(1);
        }

        mvc.perform(get(PATH+"/"+id+"/runs").header("Authorization",admin)).andExpect(status().isOk())
          .andExpect(jsonPath("$.runs.length()").value(1))
          .andExpect(jsonPath("$.runs[0].ruleName").value("Rated customer watch"))
          .andExpect(jsonPath("$.runs[0].subjectId").value(matched))
          .andExpect(jsonPath("$.runs[0].action").value("FLAG"));
        mvc.perform(get(PATH+"/"+id+"/runs").header("Authorization",manager)).andExpect(status().isForbidden());
        JsonNode inbox=send(get("/api/notifications"),manager,null,200);
        var alert=inbox.get("alerts").get(0);
        assertThat(alert.get("type").asText()).isEqualTo("CUSTOM_WORKFLOW");
        assertThat(alert.get("severity").asText()).isEqualTo("warning");
        send(put("/api/notifications/"+alert.get("key").asText()+"/read"),manager,null,204);
        mvc.perform(get("/api/notifications").header("Authorization",manager)).andExpect(status().isOk())
          .andExpect(jsonPath("$.alerts[0].read").value(true));

        draft.put("name","Renamed and paused");
        draft.put("enabled",false);
        draft.put("revision",0L);
        send(put(PATH+"/"+id),admin,draft,200);
        send(put(PATH+"/"+id),admin,draft,409);
        customer(admin,"No run while paused",5);
        assertThat(engine.scan(Instant.now())).isZero();
        var history=send(get(PATH+"/"+id+"/runs"),admin,null,200).get("runs");
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.get(0).get("ruleName").asText()).isEqualTo("Rated customer watch");
    }

    @Test void conditionsForDueDatesAndSalesPipelineFollowRealCrmRecords() throws Exception {
        var admin=login("admin","CustomWorkflowTestPassword");
        var task=send(post(PATH),admin,rule("Linked tasks","TASK_DUE","LINKED_TASK",null,3),201).get("id").asLong();
        var lead=send(post(PATH),admin,rule("Qualified follow-ups","LEAD_FOLLOWUP","LEAD_STAGE","QUALIFIED",3),201).get("id").asLong();
        var order=send(post(PATH),admin,rule("Large opportunities","NEW_ORDER","MIN_ORDER_TOTAL","100",0),201).get("id").asLong();
        var due=Instant.now().atZone(WorkflowReminders.BUSINESS_ZONE).toLocalDate().plusDays(2).toString();
        long qualifyingLead=send(post("/api/leads"),admin,Map.of("name","Qualified lead fixture","stage","QUALIFIED","followUp",due),201).get("id").asLong();
        send(post("/api/leads"),admin,Map.of("name","New lead fixture","stage","NEW","followUp",due),201);
        long qualifyingTask=send(post("/api/tasks"),admin,Map.of("title","Linked workflow fixture","dueDate",due,"contactId",qualifyingLead),201).get("id").asLong();
        send(post("/api/tasks"),admin,Map.of("title","Unlinked workflow fixture","dueDate",due),201);
        long customer=customer(admin,"Sales workflow buyer",1);
        long product=send(post("/api/products"),admin,Map.of("name","Automation test item","sku","AUTO-001","unitPrice",60,
                "unitCost",20,"taxRate",0,"reorderLevel",0,"active",true),201).get("id").asLong();
        send(post("/api/warehouses"),admin,Map.of("code","wf-store","name","Workflow warehouse","location","Smoke city","active",true),201);
        send(post("/api/orders"),admin,Map.of("customerId",customer,"warehouse","wf-store","lines",java.util.List.of(
                Map.of("productId",product,"quantity",1))),201);
        long qualifyingOrder=send(post("/api/orders"),admin,Map.of("customerId",customer,"warehouse","wf-store","lines",java.util.List.of(
                Map.of("productId",product,"quantity",2))),201).get("order").get("id").asLong();
        assertThat(engine.scan(Instant.now())).isEqualTo(3);
        assertThat(engine.scan(Instant.now())).isZero();
        verifySubject(admin,task,qualifyingTask);
        verifySubject(admin,lead,qualifyingLead);
        verifySubject(admin,order,qualifyingOrder);
        mvc.perform(get("/api/notifications").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.alerts[*].title").value(hasItems("Linked tasks","Qualified follow-ups","Large opportunities")));
    }

    private void verifySubject(String token,long rule,long subject) throws Exception {
        mvc.perform(get(PATH+"/"+rule+"/runs").header("Authorization",token)).andExpect(status().isOk())
          .andExpect(jsonPath("$.runs.length()").value(1)).andExpect(jsonPath("$.runs[0].subjectId").value(subject));
    }

    private Map<String,Object> rule(String name,String trigger,String condition,String value,int days) {
        var draft=new HashMap<String,Object>();
        draft.put("name",name);draft.put("trigger",trigger);draft.put("condition",condition);
        draft.put("conditionValue",value);draft.put("action","FLAG");draft.put("advanceDays",days);draft.put("enabled",true);
        return draft;
    }

    private long customer(String token,String name,int rating) throws Exception {
        return send(post("/api/customers"),token,Map.of("name",name,"rating",rating),201).get("id").asLong();
    }

    private String login(String user,String password) throws Exception {
        return "Bearer "+send(post("/api/auth/login"),null,Map.of("username",user,"password",password),200).get("token").asText();
    }

    private ResultActions request(MockHttpServletRequestBuilder req,String token,Object body) throws Exception {
        if(token!=null)req.header("Authorization",token);
        if(body!=null)req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req);
    }

    private JsonNode send(MockHttpServletRequestBuilder req,String token,Object body,int status) throws Exception {
        return json.readTree(request(req,token,body).andExpect(status().is(status)).andReturn().getResponse().getContentAsByteArray());
    }
}
