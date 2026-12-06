package com.crmnew.reconciliation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:payment_sandbox;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "crm.jwt-secret=never-deploy-payment-sandbox-test-key-only",
        "crm.admin-password=OnlyPaymentSandboxTestPassword",
        "CRM_PAYMENT_SANDBOX_ENABLED=true"
})
@AutoConfigureMockMvc
class PaymentSandboxIntegrationTest {
    private static final String API="/api/admin/payment-sandbox";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager tx;

    @Test void fixedScenariosRecordEvidenceWithoutWritingToFinanceLedgers() throws Exception {
        var admin=login("admin","OnlyPaymentSandboxTestPassword");
        var exact=UUID.randomUUID();
        var evidence=simulate(admin,exact,"EXACT_SETTLEMENT").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.status").value("MATCHED"))
                .andExpect(jsonPath("$.matchedAmount").value(100))
                .andExpect(jsonPath("$.eventsSeen").value(1))
                .andExpect(jsonPath("$.requestedBy").value("admin"))
                .andReturn().getResponse().getContentAsString();
        simulate(admin,exact,"EXACT_SETTLEMENT").andExpect(status().isOk()).andExpect(content().json(evidence));
        simulate(admin,exact,"AMOUNT_MISMATCH").andExpect(status().isConflict());
        simulate(admin,UUID.randomUUID(),"AMOUNT_MISMATCH").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MISMATCH"))
                .andExpect(jsonPath("$.reportedAmount").value(95))
                .andExpect(jsonPath("$.matchedAmount").value(0));
        simulate(admin,UUID.randomUUID(),"DUPLICATE_EVENT").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE_IGNORED"))
                .andExpect(jsonPath("$.matchedAmount").value(100))
                .andExpect(jsonPath("$.eventsSeen").value(2));
        for (String table: new String[]{"crm_bank_credit","crm_sale","crm_sale_payment"}) {
            assertThat(count(table)).isZero();
        }
    }

    @Test void onlyAdminCanUseSandboxAndMalformedInputFails() throws Exception {
        var admin=login("admin","OnlyPaymentSandboxTestPassword");
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/accounts").header("Authorization",admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"username":"sandbox.accountant","password":"SyntheticAccountantOnly99","role":"ACCOUNTANT"}
                    """)).andExpect(status().isCreated());
        var accountant=login("sandbox.accountant","SyntheticAccountantOnly99");
        mvc.perform(get(API).header("Authorization",accountant)).andExpect(status().isForbidden());
        simulate(accountant,UUID.randomUUID(),"EXACT_SETTLEMENT").andExpect(status().isForbidden());
        simulate(admin,UUID.randomUUID(),"NOT_SUPPORTED").andExpect(status().isBadRequest());
        mvc.perform(get(API).header("Authorization",admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
    }

    @Test void concurrentIdempotentReplayProducesOneImmutableRun() throws Exception {
        var admin=login("admin","OnlyPaymentSandboxTestPassword");
        var id=UUID.randomUUID();
        var go=new CountDownLatch(1);
        try (var worker=Executors.newFixedThreadPool(2)) {
            var first=worker.submit(() -> {go.await(); return simulate(admin,id,"DUPLICATE_EVENT")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();});
            var other=worker.submit(() -> {go.await(); return simulate(admin,id,"DUPLICATE_EVENT")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();});
            go.countDown();
            assertThat(mapper.readTree(first.get(15,TimeUnit.SECONDS)))
                .isEqualTo(mapper.readTree(other.get(15,TimeUnit.SECONDS)));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crm_payment_sandbox_run WHERE request_id=?",Long.class,id.toString()))
            .isEqualTo(1L);
    }

    @Test void disabledServiceNeitherQueriesNorAcceptsRuns() {
        var service=new PaymentSandboxService(null,null,tx,false);
        assertThat(service.workspace().enabled()).isFalse();
        assertThat(service.workspace().runs()).isEmpty();
        assertThatThrownBy(() -> service.simulate(UUID.randomUUID(),PaymentSandboxRun.Scenario.EXACT_SETTLEMENT,"admin"))
            .hasMessageContaining("404 NOT_FOUND");
    }

    private long count(String table) {return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Long.class);}
    private org.springframework.test.web.servlet.ResultActions simulate(String auth, UUID id, String scenario) throws Exception {
        return mvc.perform(post(API).header("Authorization",auth).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.createObjectNode().put("requestId",id.toString()).put("scenario",scenario).toString()));
    }
    private String login(String username, String password) throws Exception {
        byte[] result=mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.createObjectNode().put("username",username).put("password",password).toString()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return "Bearer "+mapper.readTree(result).path("token").asText();
    }
}
