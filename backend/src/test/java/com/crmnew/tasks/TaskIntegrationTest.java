package com.crmnew.tasks;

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
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:task_tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=task-test-secret-32-bytes-only-do-not-use",
    "crm.admin-password=TaskIntegrationTestPassword"
})
@AutoConfigureMockMvc
@Transactional
class TaskIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test void requiresAuthForTasks() throws Exception {
        mvc.perform(get("/api/tasks")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized());
    }

    @Test void followsRealContactAndEnforcesStatusVersion() throws Exception {
        String token=login();
        JsonNode contact=body(mvc.perform(json(post("/api/leads"),Map.of("name","Desk buyer","stage","NEW")).header("Authorization",token))
            .andExpect(status().isCreated()).andReturn());
        var yesterday=LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1);
        JsonNode created=body(mvc.perform(json(post("/api/tasks"),Map.of(
            "title","Call Desk buyer","dueDate",yesterday.toString(),"notes","Discuss replenishment","contactId",contact.get("id").asLong()))
            .header("Authorization",token)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.contactName").value("Desk buyer")).andExpect(jsonPath("$.overdue").value(true)).andReturn());
        mvc.perform(get("/api/tasks?state=OVERDUE&size=1").header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].title").value("Call Desk buyer"));
        var id=created.get("id").asLong();
        long version=created.get("version").asLong();
        JsonNode completed=body(mvc.perform(json(patch("/api/tasks/"+id+"/status"),Map.of("completed",true,"version",version))
            .header("Authorization",token)).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("COMPLETED"))
            .andExpect(jsonPath("$.overdue").value(false)).andExpect(jsonPath("$.completedAt").exists()).andReturn());
        mvc.perform(get("/api/tasks?state=OVERDUE").header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows").isEmpty());
        mvc.perform(json(patch("/api/tasks/"+id+"/status"),Map.of("completed",false,"version",version))
            .header("Authorization",token)).andExpect(status().isConflict());
        mvc.perform(json(patch("/api/tasks/"+id+"/status"),Map.of("completed",false,"version",completed.get("version").asLong()))
            .header("Authorization",token)).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("OPEN"))
            .andExpect(jsonPath("$.overdue").value(true));
        mvc.perform(json(post("/api/tasks"),Map.of("title","Bad link","dueDate",yesterday.toString(),"contactId",Long.MAX_VALUE))
            .header("Authorization",token)).andExpect(status().isBadRequest());
    }

    private String login() throws Exception {
        JsonNode user=body(mvc.perform(json(post("/api/auth/login"),Map.of("username","admin","password","TaskIntegrationTestPassword")))
            .andExpect(status().isOk()).andReturn());
        return "Bearer "+user.get("token").asText();
    }
    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req,Map<String,?> data) throws Exception{
        return req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data));
    }
    private JsonNode body(MvcResult r) throws Exception{return mapper.readTree(r.getResponse().getContentAsByteArray());}
}
