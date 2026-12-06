package com.crmnew.staff;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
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
    "spring.datasource.url=jdbc:h2:mem:staff_tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=staff-test-secret-32-bytes-only-do-not-use",
    "crm.admin-password=StaffIntegrationTestPassword"
})
@AutoConfigureMockMvc
@Transactional
class StaffIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test void directoryAndAttendanceRequireAuth() throws Exception {
        mvc.perform(get("/api/employees")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/employees/attendance")).andExpect(status().isUnauthorized());
    }

    @Test void createsEmployeeRecordsAndValidatesVersionedAttendance() throws Exception {
        String token=login();
        Map<String,Object> input=new HashMap<>(Map.of("employeeCode","emp-7","name","Sample Employee","department","Operations","active",true));
        JsonNode employee=body(mvc.perform(json(post("/api/employees"),input).header("Authorization",token))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.employeeCode").value("EMP-7")).andReturn());
        mvc.perform(json(post("/api/employees"),input).header("Authorization",token)).andExpect(status().isConflict());
        long id=employee.get("id").asLong();
        LocalDate ist=LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String url="/api/employees/"+id+"/attendance/";
        JsonNode recorded=body(mvc.perform(json(put(url+ist),Map.of("status","PRESENT")).header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.employeeName").value("Sample Employee")).andReturn());
        mvc.perform(json(put(url+ist),Map.of("status","ABSENT")).header("Authorization",token)).andExpect(status().isConflict());
        mvc.perform(json(put(url+ist),Map.of("status","HALF_DAY","version",recorded.get("version").asLong())).header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("HALF_DAY"));
        mvc.perform(json(put(url+ist.plusDays(1)),Map.of("status","PRESENT")).header("Authorization",token)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/employees/attendance?employeeId="+id).header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(1))
            .andExpect(jsonPath("$.rows[0].status").value("HALF_DAY"));
        mvc.perform(get("/api/reports/employees?from="+ist+"&to="+ist).header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0][0]").value("EMP-7"))
            .andExpect(jsonPath("$.rows[0][4]").value("HALF_DAY"));
        input.put("active",false);input.put("version",employee.get("version").asLong());
        mvc.perform(json(put("/api/employees/"+id),input).header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        mvc.perform(json(put("/api/employees/"+id),input).header("Authorization",token)).andExpect(status().isConflict());
        mvc.perform(get("/api/employees?activeOnly=true").header("Authorization",token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rows").isEmpty());
        mvc.perform(json(put(url+ist.minusDays(1)),Map.of("status","PRESENT")).header("Authorization",token))
            .andExpect(status().isConflict());
    }

    @Test void accountantCannotReadEmployeeDataThroughCaseAliases() throws Exception {
        var admin=login();
        mvc.perform(json(post("/api/admin/accounts"),Map.of("username","acct-test","password","AccountingDemoPassword","role","ACCOUNTANT"))
            .header("Authorization",admin)).andExpect(status().isCreated());
        var accountant=loginAs("acct-test","AccountingDemoPassword");
        mvc.perform(get("/api/reports/sales").header("Authorization",accountant)).andExpect(status().isOk());
        mvc.perform(get("/api/employees").header("Authorization",accountant)).andExpect(status().isForbidden());
        for(String name:List.of("employees","Employees","EMPLOYEES")){
            mvc.perform(get("/api/reports/"+name).header("Authorization",accountant)).andExpect(status().isForbidden());
            mvc.perform(get("/api/reports/"+name+"/export").header("Authorization",accountant)).andExpect(status().isForbidden());
        }
    }
    private String login() throws Exception {
        return loginAs("admin","StaffIntegrationTestPassword");
    }
    private String loginAs(String username,String password) throws Exception {
        JsonNode user=body(mvc.perform(json(post("/api/auth/login"),Map.of("username",username,"password",password)))
            .andExpect(status().isOk()).andReturn());
        return "Bearer "+user.get("token").asText();
    }
    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req,Map<String,?> data) throws Exception {
        return req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data));
    }
    private JsonNode body(MvcResult r) throws Exception{return mapper.readTree(r.getResponse().getContentAsByteArray());}
}
