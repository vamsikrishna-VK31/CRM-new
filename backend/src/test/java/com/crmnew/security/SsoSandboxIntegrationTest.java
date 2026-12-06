package com.crmnew.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:sso-sandbox;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=synthetic-sso-sandbox-crm-signing-secret",
    "crm.admin-password=SyntheticSsoAdmin987",
    "crm.mfa-key=BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
})
@AutoConfigureMockMvc
class SsoSandboxIntegrationTest {
    private static final String ISSUER = "http://127.0.0.1:19001/mock", CLIENT = "crm-sandbox";
    private static final String CHALLENGE = "/api/auth/sso-sandbox/challenge", EXCHANGE = "/api/auth/sso-sandbox/exchange";
    private static final String LINKS = "/api/admin/sso-sandbox/links";
    private static final KeyPair TRUSTED = rsa(), UNKNOWN = rsa();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SessionRepository sessions;
    @Autowired AccountProtections protections;
    @Autowired AuthenticatorCodes codes;
    @Autowired SsoSandboxSettings configuration;

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry env) {
        env.add("crm.sso-sandbox.enabled", () -> "true");
        env.add("crm.sso-sandbox.issuer", () -> ISSUER);
        env.add("crm.sso-sandbox.client-id", () -> CLIENT);
        env.add("crm.sso-sandbox.public-key", () -> Base64.getEncoder().encodeToString(TRUSTED.getPublic().getEncoded()));
    }

    @Test void validatesAssertionAndLocalRoleThenUnlinkRevokesTheSession() throws Exception {
        String admin = login("admin","SyntheticSsoAdmin987","192.0.2.10");
        long user = account(admin,"sandbox.external-user","SALES_EXECUTIVE");
        long notSynthetic = account(admin,"normal-user","SALES_EXECUTIVE");
        long owner = account(admin,"sandbox.owner","BUSINESS_OWNER");
        long unavailable = account(admin,"sandbox.disabled","SALES_EXECUTIVE");
        mvc.perform(put("/api/admin/accounts/"+unavailable).with(r->{r.setRemoteAddr("192.0.2.10");return r;})
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("version",0,"role","SALES_EXECUTIVE","enabled",false)))
            .header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isOk());
        mvc.perform(body(LINKS,Map.of("accountId",notSynthetic,"subject","not-synthetic")).header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isConflict());
        mvc.perform(body(LINKS,Map.of("accountId",owner,"subject","owner")).header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isConflict());
        mvc.perform(body(LINKS,Map.of("accountId",unavailable,"subject","disabled")).header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isConflict());
        mvc.perform(body(LINKS, Map.of("accountId",user,"subject","valid-link"))).andExpect(status().isUnauthorized());
        mvc.perform(body(LINKS, Map.of("accountId",user,"subject","valid-link")).header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isNoContent());

        mvc.perform(post(CHALLENGE)).andExpect(status().isForbidden());
        TestChallenge c = challenge("192.0.2.11");
        String valid = signed(TRUSTED, ISSUER, List.of(CLIENT), null, "valid-link", c.nonce, Instant.now(), 60);
        mvc.perform(body(EXCHANGE, Map.of("idToken",valid)).cookie(c.cookie)).andExpect(status().isForbidden());
        mvc.perform(exchange(valid,new Cookie(c.cookie.getName(),"a".repeat(43)),"192.0.2.11")).andExpect(status().isUnauthorized());
        mvc.perform(exchange(signed(UNKNOWN,ISSUER,List.of(CLIENT),null,"valid-link",c.nonce,Instant.now(),60),c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());
        mvc.perform(exchange(signed(TRUSTED,"http://127.0.0.1:19002/mock",List.of(CLIENT),null,"valid-link",c.nonce,Instant.now(),60),c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());
        mvc.perform(exchange(signed(TRUSTED,ISSUER,List.of("other"),null,"valid-link",c.nonce,Instant.now(),60),c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());
        mvc.perform(exchange(signed(TRUSTED,ISSUER,List.of(CLIENT,"other"),"other","valid-link",c.nonce,Instant.now(),60),c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());
        mvc.perform(exchange(signed(TRUSTED,ISSUER,List.of(CLIENT),null,"valid-link",c.nonce,Instant.now().minusSeconds(80),5),c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());
        mvc.perform(exchange(signed(TRUSTED,ISSUER,List.of(CLIENT),null,"valid-link","different",Instant.now(),60),c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());
        mvc.perform(exchange(signed(TRUSTED,ISSUER,List.of(CLIENT),null,"valid-link",c.nonce,Instant.now().plusSeconds(30),60),c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());

        var accepted = mvc.perform(exchange(valid,c.cookie,"192.0.2.11"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("SALES_EXECUTIVE"))
            .andExpect(jsonPath("$.username").value("sandbox.external-user"))
            .andExpect(header().string("Cache-Control","no-store")).andReturn();
        Cookie refresh = accepted.getResponse().getCookie("crm_refresh");
        assertThat(refresh).isNotNull();
        assertThat(sessions.findById(refresh.getValue().substring(0,36)).orElseThrow().sandboxRevision).isEqualTo(configuration.revision);
        String bearer = bearer(accepted);
        mvc.perform(get("/api/leads").header(HttpHeaders.AUTHORIZATION,bearer)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/accounts").header(HttpHeaders.AUTHORIZATION,bearer)).andExpect(status().isForbidden());
        mvc.perform(exchange(valid,c.cookie,"192.0.2.11")).andExpect(status().isUnauthorized());

        mvc.perform(delete(LINKS+"/"+user).header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isNoContent());
        mvc.perform(get("/api/leads").header(HttpHeaders.AUTHORIZATION,bearer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header("X-CRM-Session-Request","1").cookie(refresh)).andExpect(status().isUnauthorized());
        TestChallenge newChallenge = challenge("192.0.2.12");
        mvc.perform(exchange(signed(TRUSTED,ISSUER,List.of(CLIENT),null,"valid-link",newChallenge.nonce,Instant.now(),60),
            newChallenge.cookie,"192.0.2.12")).andExpect(status().isUnauthorized());
    }

    @Test void externalIdentityCannotSkipLocalMfa() throws Exception {
        String admin = login("admin","SyntheticSsoAdmin987","192.0.2.21");
        long user = account(admin,"sandbox.mfa-user","SALES_EXECUTIVE");
        mvc.perform(body(LINKS,Map.of("accountId",user,"subject","mfa-link")).header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isNoContent());
        String userToken = login("sandbox.mfa-user","SyntheticSsoUser987","192.0.2.21");
        var setup = read(mvc.perform(body("/api/auth/authenticator/setup",Map.of("password","SyntheticSsoUser987"))
            .header(HttpHeaders.AUTHORIZATION,userToken)).andExpect(status().isOk()).andReturn());
        assertThat(setup.get("key").asText()).isNotBlank();
        byte[] secret = codes.decrypt(user,protections.findById(user).orElseThrow().pendingSecret);
        String prev = AuthenticatorCodes.code(secret,Instant.now().getEpochSecond()/30-1);
        mvc.perform(body("/api/auth/authenticator/confirm",Map.of("password","SyntheticSsoUser987","code",prev))
            .header(HttpHeaders.AUTHORIZATION,userToken)).andExpect(status().isNoContent());
        TestChallenge first = challenge("192.0.2.22");
        var assertion = signed(TRUSTED,ISSUER,List.of(CLIENT),null,"mfa-link",first.nonce,Instant.now(),60);
        mvc.perform(exchange(assertion,first.cookie,"192.0.2.22")).andExpect(status().isUnauthorized());
        TestChallenge second = challenge("192.0.2.22");
        assertion = signed(TRUSTED,ISSUER,List.of(CLIENT),null,"mfa-link",second.nonce,Instant.now(),60);
        String live = AuthenticatorCodes.code(secret,Instant.now().getEpochSecond()/30);
        mvc.perform(body(EXCHANGE,Map.of("idToken",assertion,"code",live)).cookie(second.cookie)
            .header("X-CRM-Session-Request","1")).andExpect(status().isOk());
    }

    @Test void enabledConfigurationRejectsCommercialIssuer() {
        String key = Base64.getEncoder().encodeToString(TRUSTED.getPublic().getEncoded());
        assertThrows(IllegalArgumentException.class, () -> new SsoSandboxSettings(true,"https://provider.example.com",CLIENT,key));
        assertThat(new SsoSandboxSettings(false,"","", "").decoder).isNull();
        assertThat(new SsoSandboxSettings(true,ISSUER,CLIENT,key).revision)
            .isNotEqualTo(new SsoSandboxSettings(true,ISSUER,CLIENT,key).revision);
    }

    private long account(String admin,String name,String role) throws Exception {
        return read(mvc.perform(body("/api/admin/accounts",Map.of("username",name,"password","SyntheticSsoUser987","role",role))
                .header(HttpHeaders.AUTHORIZATION,admin)).andExpect(status().isCreated()).andReturn()).get("id").asLong();
    }
    private String login(String username,String password,String remote) throws Exception {
        return bearer(mvc.perform(body("/api/auth/login",Map.of("username",username,"password",password))
            .with(r->{r.setRemoteAddr(remote);return r;})).andExpect(status().isOk()).andReturn());
    }
    private TestChallenge challenge(String remote) throws Exception {
        var r = mvc.perform(post(CHALLENGE).with(x->{x.setRemoteAddr(remote);return x;})
            .header("X-CRM-Session-Request","1"))
            .andExpect(status().isOk()).andExpect(header().string("Set-Cookie",containsString("HttpOnly")))
            .andExpect(header().string("Set-Cookie",containsString("SameSite=Strict"))).andReturn();
        return new TestChallenge(read(r).get("nonce").asText(),r.getResponse().getCookie("crm_sso_sandbox_state"));
    }
    private MockHttpServletRequestBuilder exchange(String jwt,Cookie cookie,String remote) throws Exception {
        return body(EXCHANGE,Map.of("idToken",jwt)).cookie(cookie)
            .header("X-CRM-Session-Request","1").with(x->{x.setRemoteAddr(remote);return x;});
    }
    private record TestChallenge(String nonce,Cookie cookie) {}
    private MockHttpServletRequestBuilder body(String path,Map<String,?> payload) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload));
    }
    private JsonNode read(MvcResult r) throws Exception { return json.readTree(r.getResponse().getContentAsByteArray()); }
    private String bearer(MvcResult r) throws Exception { return "Bearer "+read(r).get("token").asText(); }

    private static KeyPair rsa() {
        try { var factory = KeyPairGenerator.getInstance("RSA"); factory.initialize(2048); return factory.generateKeyPair(); }
        catch (Exception e) { throw new RuntimeException(e); }
    }
    private static String signed(KeyPair pair,String issuer,List<String> audience,String azp,String subject,String nonce,Instant issue,long ttl) throws JOSEException {
        var builder = new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(subject)
            .issueTime(Date.from(issue)).expirationTime(Date.from(issue.plusSeconds(ttl))).claim("nonce",nonce);
        if (azp != null) builder.claim("azp",azp);
        // IDP role claims must have no authority inside CRM.
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256),builder.claim("role","SUPER_ADMIN").build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) pair.getPrivate()));
        return jwt.serialize();
    }
}
