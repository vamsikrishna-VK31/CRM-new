package com.crmnew.notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:notification_sandbox;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=notification-sandbox-test-secret-minimum-size",
    "crm.admin-password=NotificationIntegrationPassword",
    "crm.notification-sandbox-enabled=true"
})
@AutoConfigureMockMvc
class NotificationSandboxIntegrationTest {
    private static final String PATH = "/api/admin/notification-sandbox";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired NotificationSandbox sandbox;
    @Autowired SandboxDeliveries deliveries;

    @Test void simulatedRoutesRejectRealRecipientsAndRequireSuperAdmin() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        String admin = login("admin", "NotificationIntegrationPassword");
        mvc.perform(body("/api/admin/accounts", Map.of("username", "sandbox.owner", "role", "BUSINESS_OWNER",
                "password", "SandboxOwnerIntegrationPassword")).header("Authorization", admin))
            .andExpect(status().isCreated());
        String owner = login("sandbox.owner", "SandboxOwnerIntegrationPassword");
        String requestId = UUID.randomUUID().toString();
        var email = Map.of("requestId", requestId, "channel", "EMAIL", "scenario", "DELIVER");
        mvc.perform(get(PATH).header("Authorization", owner)).andExpect(status().isForbidden());
        mvc.perform(body(PATH, email).header("Authorization", owner)).andExpect(status().isForbidden());
        mvc.perform(post(PATH + "/" + requestId + "/retry").header("Authorization", owner)).andExpect(status().isForbidden());
        mvc.perform(body(PATH, Map.of("requestId", requestId, "channel", "EMAIL", "scenario", "DELIVER",
                "recipient", "example@example.invalid")).header("Authorization", admin)).andExpect(status().isBadRequest());
        mvc.perform(body(PATH, Map.of("requestId", "1-2-3-4-5", "channel", "EMAIL", "scenario", "DELIVER"))
                .header("Authorization", admin)).andExpect(status().isBadRequest());

        var first = mvc.perform(body(PATH, email).header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.status").value("SIMULATED_DELIVERED"))
            .andExpect(jsonPath("$.attempts").value(1))
            .andExpect(jsonPath("$.requestedBy").value("admin"))
            .andExpect(jsonPath("$.lastAttemptBy").value("admin"))
            .andExpect(jsonPath("$.recipient").doesNotExist())
            .andReturn().getResponse().getContentAsString();
        var replay = mvc.perform(body(PATH, email).header("Authorization", admin)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(replay)).isEqualTo(json.readTree(first));
        mvc.perform(body(PATH, Map.of("requestId", requestId, "channel", "SMS", "scenario", "DELIVER"))
                .header("Authorization", admin)).andExpect(status().isConflict());
        mvc.perform(get(PATH).header("Authorization", admin)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.messages[?(@.requestId == '" + requestId + "')].channel").value("EMAIL"));
    }

    @Test void suppressionAndExplicitRetryDoNotCauseExtraAttempts() throws Exception {
        String admin = login("admin", "NotificationIntegrationPassword");
        var suppressed = UUID.randomUUID().toString();
        mvc.perform(body(PATH, Map.of("requestId", suppressed, "channel", "SMS", "scenario", "SUPPRESS"))
                .header("Authorization", admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SUPPRESSED")).andExpect(jsonPath("$.attempts").value(0))
            .andExpect(jsonPath("$.lastAttemptBy").doesNotExist());
        mvc.perform(post(PATH + "/" + suppressed + "/retry").header("Authorization", admin)).andExpect(status().isConflict());
        assertThat(deliveries.findById(UUID.fromString(suppressed)).orElseThrow().attempts).isZero();

        var retry = UUID.randomUUID().toString();
        mvc.perform(body(PATH, Map.of("requestId", retry, "channel", "SMS", "scenario", "RETRY_ONCE"))
                .header("Authorization", admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("RETRY_PENDING")).andExpect(jsonPath("$.attempts").value(1));
        for (int round = 0; round < 2; round++) {
            mvc.perform(post(PATH + "/" + retry + "/retry").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("SIMULATED_DELIVERED")).andExpect(jsonPath("$.attempts").value(2))
                .andExpect(jsonPath("$.lastAttemptBy").value("admin"));
        }
        mvc.perform(post(PATH + "/" + UUID.randomUUID() + "/retry").header("Authorization", admin))
            .andExpect(status().isNotFound());
    }

    @Test void concurrentSubmissionsAndRetriesAreIdempotentInTheDatabase() throws Exception {
        var id = UUID.randomUUID();
        var notice = new NotificationSandbox.TestNotice(id, SandboxDelivery.Channel.EMAIL, SandboxDelivery.Scenario.RETRY_ONCE);
        var created = together(() -> sandbox.record(notice, "first-admin"), () -> sandbox.record(notice, "second-admin"));
        assertThat(created.getFirst()).isEqualTo(created.getLast());
        var retried = together(() -> sandbox.retry(id, "first-retry"), () -> sandbox.retry(id, "second-retry"));
        assertThat(retried.getFirst()).isEqualTo(retried.getLast());
        assertThat(retried.getFirst().attempts()).isEqualTo(2);
        assertThat(retried.getFirst().requestedBy()).isEqualTo(created.getFirst().requestedBy());
        assertThat(deliveries.findById(id).orElseThrow().attempts).isEqualTo(2);
    }

    private <T> java.util.List<T> together(Callable<T> first, Callable<T> second) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> { start.await(); return first.call(); });
            var right = pool.submit(() -> { start.await(); return second.call(); });
            start.countDown();
            return java.util.List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
        }
    }

    private String login(String username, String password) throws Exception {
        var result = mvc.perform(body("/api/auth/login", Map.of("username", username, "password", password)))
            .andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsByteArray()).get("token").asText();
    }

    private MockHttpServletRequestBuilder body(String path, Map<String, ?> data) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(data));
    }
}
