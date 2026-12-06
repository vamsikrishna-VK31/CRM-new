package com.crmnew.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
 "spring.datasource.url=jdbc:h2:mem:account-protection;DB_CLOSE_DELAY=-1",
 "spring.jpa.hibernate.ddl-auto=create-drop",
 "crm.jwt-secret=synthetic-account-protection-test-signing-secret",
 "crm.admin-password=RecoveryIntegration987",
 "crm.mfa-key=BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
})
@AutoConfigureMockMvc
class AccountProtectionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountRepository accounts;
    @Autowired AccountProtections protections;
    @Autowired AuthenticatorCodes codes;
    private static final String PASSWORD="Temporary-password-998";
    private static final String CHANGED="Recovered-password-225";

    @Test void recoveryCodesAreHashedSingleUseAndInvalidateOnlyOlderSessions() throws Exception {
        var admin=bearer(login("admin","RecoveryIntegration987",null,"198.51.100.21"));
        var account=create(admin,"recover.user","SALES_EXECUTIVE");
        var old=bearer(login("recover.user",PASSWORD,null,"198.51.100.21"));
        String p="/api/admin/accounts/"+account.get("id").asLong()+"/password-recovery";
        mvc.perform(postBody(p,Map.of("version",0)).header("Authorization",old)).andExpect(status().isForbidden());
        var issued=read(mvc.perform(postBody(p,Map.of("version",0)).header("Authorization",admin))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn());
        String code=issued.get("code").asText();
        assertThat(protections.findById(account.get("id").asLong()).orElseThrow().resetHash)
            .isEqualTo(AuthenticatorCodes.hash(code)).isNotEqualTo(code);
        var input=Map.of("username","recover.user","code",code,"password",CHANGED);
        mvc.perform(postBody("/api/auth/password-recovery",input)).andExpect(status().isForbidden());
        mvc.perform(postBody("/api/auth/password-recovery",input).header("X-CRM-Session-Request","1"))
            .andExpect(status().isNoContent());
        mvc.perform(postBody("/api/auth/password-recovery",input).header("X-CRM-Session-Request","1"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/leads").header("Authorization",old)).andExpect(status().isUnauthorized());
        assertThat(bearer(login("recover.user",CHANGED,null,"198.51.100.21"))).startsWith("Bearer ");
    }

    @Test void enrollmentRevokesPreMfaSessionAndRejectsAlreadyUsedStep() throws Exception {
        var admin=bearer(login("admin","RecoveryIntegration987",null,"198.51.100.22"));
        long id=create(admin,"factor.user","MANAGER").get("id").asLong();
        var old=bearer(login("factor.user",PASSWORD,null,"198.51.100.22"));
        String base="/api/auth/authenticator";
        var enrollment=read(mvc.perform(postBody(base+"/setup",Map.of("password",PASSWORD)).header("Authorization",old))
            .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL,"no-store")).andReturn());
        var db=protections.findById(id).orElseThrow();
        assertThat(db.pendingSecret).doesNotContain(enrollment.get("key").asText());
        var secret=codes.decrypt(id,db.pendingSecret);
        long step=Instant.now().getEpochSecond()/30;
        // Use the prior time step to confirm and the current time step for the first login.
        String confirmed=AuthenticatorCodes.code(secret,step-1);
        mvc.perform(postBody(base+"/confirm",Map.of("password",PASSWORD,"code",confirmed)).header("Authorization",old))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/leads").header("Authorization",old)).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest("factor.user",PASSWORD,null,"198.51.100.22")).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest("factor.user",PASSWORD,confirmed,"198.51.100.22")).andExpect(status().isUnauthorized());
        String fresh=AuthenticatorCodes.code(secret,Instant.now().getEpochSecond()/30);
        login("factor.user",PASSWORD,fresh,"198.51.100.22");
        mvc.perform(loginRequest("factor.user",PASSWORD,fresh,"198.51.100.22")).andExpect(status().isUnauthorized());
        assertThat(protections.findById(id).orElseThrow().pendingSecret).isNull();
    }

    @Test void writeRestrictionsApplyToExistingBearerAndCannotGrantNewAccess() throws Exception {
        var admin=bearer(login("admin","RecoveryIntegration987",null,"198.51.100.23"));
        create(admin,"policy.manager","MANAGER");
        var manager=bearer(login("policy.manager",PASSWORD,null,"198.51.100.23"));
        String policy="/api/admin/write-permissions/";
        String next=policy+"MANAGER/APPROVE_QUOTES";
        var body=Map.of("restricted",true);
        mvc.perform(put(next).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)).header("Authorization",manager))
            .andExpect(status().isForbidden());
        mvc.perform(put(policy+"SALES_EXECUTIVE/APPROVE_QUOTES").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsBytes(body)).header("Authorization",admin)).andExpect(status().isBadRequest());
        var saved=read(mvc.perform(put(next).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)).header("Authorization",admin))
            .andExpect(status().isOk()).andReturn());
        mvc.perform(postBody("/api/orders/999999/approve",Map.of("version",0)).header("Authorization",manager))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/write-restrictions").header("Authorization",manager))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0]").value("APPROVE_QUOTES"));
        mvc.perform(put(next).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("version",saved.get("version").asLong(),"restricted",false)))
            .header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(postBody("/api/orders/999999/approve",Map.of("version",0)).header("Authorization",manager))
            .andExpect(status().isNotFound());
    }

    @Test void totpMatchesReferenceVector() {
        assertThat(AuthenticatorCodes.code("12345678901234567890".getBytes(java.nio.charset.StandardCharsets.US_ASCII),1)).isEqualTo("287082");
    }
    private MockHttpServletRequestBuilder postBody(String path,Object value)throws Exception{
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value));
    }
    private JsonNode read(MvcResult r)throws Exception{return json.readTree(r.getResponse().getContentAsByteArray());}
    private String bearer(MvcResult r)throws Exception{return "Bearer "+read(r).get("token").asText();}
    private MockHttpServletRequestBuilder loginRequest(String user,String password,String code,String ip)throws Exception{
        var body=new java.util.HashMap<>(Map.of("username",user,"password",password));if(code!=null)body.put("code",code);
        return postBody("/api/auth/login",body).with(req->{req.setRemoteAddr(ip);return req;});
    }
    private MvcResult login(String user,String password,String code,String ip)throws Exception{
        return mvc.perform(loginRequest(user,password,code,ip)).andExpect(status().isOk()).andReturn();
    }
    private JsonNode create(String admin,String user,String role)throws Exception{
        return read(mvc.perform(postBody("/api/admin/accounts",Map.of("username",user,"password",PASSWORD,"role",role))
            .header("Authorization",admin)).andExpect(status().isCreated()).andReturn());
    }
}
