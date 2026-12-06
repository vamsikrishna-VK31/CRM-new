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
    @Test void recordsCurrentAssignmentsAndOutcomesWithoutAllowingDuplicateOwners() throws Exception {
        String admin=login();
        long first=employee(admin,"EMP-ASGN-1",true), other=employee(admin,"EMP-ASGN-2",true), inactive=employee(admin,"EMP-ASGN-3",false);
        long lead=body(mvc.perform(json(post("/api/leads"),Map.of("name","North Lead","stage","WON")).header("Authorization",admin))
            .andExpect(status().isCreated()).andReturn()).get("id").asLong();
        long customer=body(mvc.perform(json(post("/api/customers"),Map.of("name","Assignment Customer")).header("Authorization",admin))
            .andExpect(status().isCreated()).andReturn()).get("id").asLong();
        long product=body(mvc.perform(json(post("/api/products"),Map.of("name","Assignment Item","sku","ASSIGN-ITEM","unitPrice",10,"unitCost",5,"active",true,"taxRate",0,"reorderLevel",0))
            .header("Authorization",admin)).andExpect(status().isCreated()).andReturn()).get("id").asLong();
        long order=body(mvc.perform(json(post("/api/orders"),Map.of("customerId",customer,"warehouse","Main","lines",List.of(Map.of("productId",product,"quantity",1))))
            .header("Authorization",admin)).andExpect(status().isCreated()).andReturn()).get("order").get("id").asLong();
        String url="/api/employees/"+first+"/assignments", otherUrl="/api/employees/"+other+"/assignments";
        var input=Map.of("kind","LEAD","recordId",lead);
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/employees/"+inactive+"/assignments"),input).header("Authorization",admin)).andExpect(status().isConflict());
        var saved=body(mvc.perform(json(post(url),input).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.label").value("North Lead"))
            .andExpect(jsonPath("$.assignedBy").value("admin")).andReturn());
        long assignmentId=saved.get("id").asLong(), version=saved.get("version").asLong();
        mvc.perform(json(post(url),input).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(assignmentId));
        mvc.perform(json(post(otherUrl),input).header("Authorization",admin)).andExpect(status().isConflict());
        mvc.perform(json(post(url),Map.of("kind","LEAD","recordId",customer)).header("Authorization",admin)).andExpect(status().isNotFound());
        mvc.perform(json(post(url),Map.of("kind","ORDER","recordId",order)).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("QUOTATION"));
        mvc.perform(get(url+"?size=1").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.rows.length()").value(1)).andExpect(jsonPath("$.hasNext").value(true))
            .andExpect(jsonPath("$.activeLeads").value(1)).andExpect(jsonPath("$.wonLeads").value(1))
            .andExpect(jsonPath("$.activeOrders").value(1)).andExpect(jsonPath("$.deliveredOrders").value(0));
        String release="/"+assignmentId+"/release";
        mvc.perform(json(post(otherUrl+release),Map.of("version",version)).header("Authorization",admin)).andExpect(status().isNotFound());
        mvc.perform(json(post(url+release),Map.of("version",version+1)).header("Authorization",admin)).andExpect(status().isConflict());
        mvc.perform(json(post(url+release),Map.of("version",version)).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.releasedAt").isNotEmpty());
        mvc.perform(get(url).header("Authorization",admin)).andExpect(status().isOk()).andExpect(jsonPath("$.wonLeads").value(0));
        mvc.perform(delete("/api/leads/"+lead).header("Authorization",admin)).andExpect(status().isConflict());
        mvc.perform(json(post(otherUrl),input).header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(get(otherUrl).header("Authorization",admin)).andExpect(status().isOk()).andExpect(jsonPath("$.wonLeads").value(1));

        mvc.perform(post("/api/orders/"+order+"/cancel").header("Authorization",admin)).andExpect(status().isOk());
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Kolkata"));
        mvc.perform(get("/api/employees/"+first+"/performance?from="+today+"&to="+today).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.outcomes.cancelledOrders").value(1))
            .andExpect(jsonPath("$.outcomes.wonLeads").value(0))
            .andExpect(jsonPath("$.evidence[0].recordId").value(order));

        mvc.perform(json(post("/api/admin/accounts"),Map.of("username","staff-view-sale","password","AssignmentRolePassword","role","SALES_EXECUTIVE"))
            .header("Authorization",admin)).andExpect(status().isCreated());
        mvc.perform(get(url).header("Authorization",loginAs("staff-view-sale","AssignmentRolePassword"))).andExpect(status().isForbidden());
    }
    @Test void preservesReleasedHistoryAndAssignsFirstTerminalEvidenceToTheThenCurrentEmployee() throws Exception {
        String admin=login();
        long first=employee(admin,"EMP-EVIDENCE-1",true),other=employee(admin,"EMP-EVIDENCE-2",true);
        var created=body(mvc.perform(json(post("/api/leads"),Map.of("name","Original lead")).header("Authorization",admin))
            .andExpect(status().isCreated()).andReturn());
        long id=created.get("id").asLong();
        var lead="/api/leads/"+id;
        var a="/api/employees/"+first+"/assignments";
        var b="/api/employees/"+other+"/assignments";
        var command=Map.of("kind","LEAD","recordId",id);
        var slot=body(mvc.perform(json(post(a),command).header("Authorization",admin)).andExpect(status().isOk()).andReturn());
        var won=body(mvc.perform(json(patch(lead+"/stage"),Map.of("stage","WON","version",created.get("version").asLong()))
            .header("Authorization",admin)).andExpect(status().isOk()).andReturn());
        mvc.perform(json(post(a+"/"+slot.get("id").asLong()+"/release"),Map.of("version",slot.get("version").asLong()))
            .header("Authorization",admin)).andExpect(status().isOk());
        var otherSlot=body(mvc.perform(json(post(b),command).header("Authorization",admin))
            .andExpect(status().isOk()).andReturn());
        var reopened=body(mvc.perform(json(put(lead),Map.of("name","Renamed lead","stage","NEW","version",won.get("version").asLong()))
            .header("Authorization",admin)).andExpect(status().isOk()).andReturn());
        mvc.perform(json(put(lead),Map.of("name","Renamed lead","stage","LOST","version",reopened.get("version").asLong()))
            .header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(json(post(b+"/"+otherSlot.get("id").asLong()+"/release"),Map.of("version",otherSlot.get("version").asLong()))
            .header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(json(post(a),command).header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(get(a+"/history").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.rows.length()").value(1)).andExpect(jsonPath("$.rows[0].label").value("Original lead"))
            .andExpect(jsonPath("$.rows[0].releaseState").value("WON")).andExpect(jsonPath("$.rows[0].releasedBy").value("admin"));
        mvc.perform(get(b+"/history").header("Authorization",admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.rows[0].label").value("Renamed lead")).andExpect(jsonPath("$.rows[0].releaseState").value("LOST"));
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String firstPerformance="/api/employees/"+first+"/performance";
        mvc.perform(get(firstPerformance+"?from="+today+"&to="+today)).andExpect(status().isUnauthorized());
        mvc.perform(json(put("/api/employees/"+first+"/attendance/"+today),Map.of("status","PRESENT")).header("Authorization",admin))
            .andExpect(status().isOk());
        mvc.perform(get(firstPerformance+"?from="+today+"&to="+today).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.assignments.started").value(2))
            .andExpect(jsonPath("$.assignments.released").value(1)).andExpect(jsonPath("$.attendance.present").value(1))
            .andExpect(jsonPath("$.attendance.absent").value(0)).andExpect(jsonPath("$.outcomes.wonLeads").value(1))
            .andExpect(jsonPath("$.evidence[0].recordId").value(id));
        mvc.perform(get("/api/employees/"+other+"/performance?from="+today+"&to="+today).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.outcomes.lostLeads").value(0))
            .andExpect(jsonPath("$.evidence").isEmpty());
        mvc.perform(get(firstPerformance+"?from="+today.minusDays(366)+"&to="+today).header("Authorization",admin))
            .andExpect(status().isBadRequest());
    }
    private long employee(String token,String code,boolean active) throws Exception {
        return body(mvc.perform(json(post("/api/employees"),Map.of("employeeCode",code,"name",code,"department","Sales","active",active))
            .header("Authorization",token)).andExpect(status().isCreated()).andReturn()).get("id").asLong();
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
