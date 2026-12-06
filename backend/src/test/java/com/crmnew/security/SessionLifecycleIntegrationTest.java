package com.crmnew.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
 "spring.datasource.url=jdbc:h2:mem:session-lifecycle;DB_CLOSE_DELAY=-1",
 "spring.jpa.hibernate.ddl-auto=create-drop",
 "crm.jwt-secret=local-session-test-jwt-strong-enough-secret",
 "crm.admin-password=SessionIntegration987",
 "crm.session-cookie-secure=true"
})
@AutoConfigureMockMvc
class SessionLifecycleIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SessionRepository sessions;

    @Test void rotatingAndLoggingOutRevokesAccessAndRequiresBrowserMarker() throws Exception {
        MvcResult login = login();
        String header = login.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertNotNull(header);
        assertTrue(header.contains("HttpOnly") && header.contains("Secure") && header.contains("SameSite=Strict"));
        assertTrue(header.contains("Path=/api/auth"));
        Cookie first = cookie(login);
        String firstBearer = bearer(login);
        var persisted = sessions.findById(first.getValue().substring(0,36)).orElseThrow();
        assertNotEquals(first.getValue(), persisted.refreshHash);
        assertEquals(64,persisted.refreshHash.length());

        mvc.perform(post("/api/auth/refresh").cookie(first)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").cookie(first)).andExpect(status().isForbidden());
        mvc.perform(get("/api/leads").cookie(first)).andExpect(status().isUnauthorized());

        MvcResult rotated=mvc.perform(post("/api/auth/refresh").cookie(first).header("X-CRM-Session-Request","1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn();
        Cookie second=cookie(rotated);
        assertNotEquals(first.getValue(),second.getValue());
        mvc.perform(post("/api/auth/refresh").cookie(first).header("X-CRM-Session-Request","1"))
                .andExpect(status().isConflict()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(get("/api/leads").header(HttpHeaders.AUTHORIZATION,bearer(rotated))).andExpect(status().isOk());

        mvc.perform(post("/api/auth/logout").cookie(second).header("X-CRM-Session-Request","1"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/leads").header(HttpHeaders.AUTHORIZATION,firstBearer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").cookie(second).header("X-CRM-Session-Request","1")).andExpect(status().isUnauthorized());
    }

    @Test void previousCookieReusedAfterRaceWindowRevokesFamily() throws Exception {
        MvcResult login=login();
        Cookie first=cookie(login);
        MvcResult rotated=mvc.perform(post("/api/auth/refresh").cookie(first).header("X-CRM-Session-Request","1"))
                .andExpect(status().isOk()).andReturn();
        var row=sessions.findById(first.getValue().substring(0,36)).orElseThrow();
        row.rotatedAt=Instant.now().minusSeconds(20);
        sessions.saveAndFlush(row);
        mvc.perform(post("/api/auth/refresh").cookie(first).header("X-CRM-Session-Request","1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/leads").header(HttpHeaders.AUTHORIZATION,bearer(rotated))).andExpect(status().isUnauthorized());
    }

    private Cookie cookie(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getCookie("crm_refresh"));
    }
    private String bearer(MvcResult result) throws Exception {
        return "Bearer "+json.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }
    private MvcResult login() throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"SessionIntegration987\"}"))
                .andExpect(status().isOk()).andReturn();
    }
}
