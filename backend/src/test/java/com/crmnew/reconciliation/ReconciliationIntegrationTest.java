package com.crmnew.reconciliation;

import com.crmnew.sales.Payment;
import com.crmnew.sales.PaymentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:bank_reconciliation;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "crm.jwt-secret=never-deploy-bank-reconciliation-test-only-key",
        "crm.admin-password=OnlyReconciliationTestPassword"
})
@AutoConfigureMockMvc
@Transactional
class ReconciliationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired PaymentRepository payments;

    @Test void importsValidatedCreditsAndRejectsDuplicateBatchesAtomically() throws Exception {
        String auth = login();
        mvc.perform(multipart("/api/reconciliation/import").file(csv("XX-1,2026-01-05,16.50\nXX-2,2026-01-07,17.50\n"))
                        .header("Authorization", auth))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.created").value(2));
        mvc.perform(multipart("/api/reconciliation/import").file(csv("XX-3,2026-01-06,26.50\nXX-1,2026-01-05,16.50\n"))
                        .header("Authorization", auth))
                .andExpect(status().isConflict());
        mvc.perform(multipart("/api/reconciliation/import").file(csv("XX-3,2026-01-06,26.50\nXX-3,2026-01-05,16.50\n"))
                        .header("Authorization", auth))
                .andExpect(status().isConflict());
        mvc.perform(multipart("/api/reconciliation/import").file(csv("XX-3,2026-01-06,26.50\n=BAD,2026-01-05,16.50\n"))
                        .header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/reconciliation/import").file(csv("XX-3,2026-02-30,26.50\n"))
                        .header("Authorization", auth)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/reconciliation").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].reference").value("XX-2"))
                .andExpect(jsonPath("$.rows[0].importedBy").value("admin"))
                .andExpect(jsonPath("$.rows[0].status").value("UNMATCHED"));
    }

    @Test void onlyExactUniqueNonCashPaymentMatchesAndCanRetry() throws Exception {
        String auth = login();
        long exact = payment("MATCH-PAY", "19.90", Payment.Method.UPI);
        long mismatch = payment("MISMATCH-PAY", "19.80", Payment.Method.BANK_TRANSFER);
        long cash = payment("CASH-PAY", "19.90", Payment.Method.CASH);
        mvc.perform(multipart("/api/reconciliation/import").file(csv("MATCH-1,2026-01-08,19.90\nMATCH-2,2026-01-05,19.90\n"))
                        .header("Authorization", auth)).andExpect(status().isCreated());
        var rows = mapper.readTree(mvc.perform(get("/api/reconciliation").header("Authorization", auth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("rows");
        long one = rows.get(0).path("id").asLong(), two = rows.get(1).path("id").asLong();
        match(auth, one, mismatch).andExpect(status().isConflict());
        match(auth, one, cash).andExpect(status().isConflict());
        var first = match(auth, one, exact).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MATCHED")).andExpect(jsonPath("$.paymentId").value(exact))
                .andExpect(jsonPath("$.matchedBy").value("admin")).andReturn().getResponse().getContentAsByteArray();
        String when = mapper.readTree(first).path("matchedAt").asText();
        match(auth, one, exact).andExpect(status().isOk()).andExpect(jsonPath("$.matchedAt").value(when));
        match(auth, two, exact).andExpect(status().isConflict());
        mvc.perform(get("/api/reconciliation").header("Authorization", auth))
                .andExpect(jsonPath("$.rows[0].paymentId").value(exact))
                .andExpect(jsonPath("$.rows[1].status").value("UNMATCHED"));
    }

    @Test void gatesAnonymousRequests() throws Exception {
        mvc.perform(get("/api/reconciliation")).andExpect(status().isUnauthorized());
        mvc.perform(multipart("/api/reconciliation/import").file(csv("XX-1,2026-01-05,16.50\n")))
                .andExpect(status().isUnauthorized());
    }

    private org.springframework.test.web.servlet.ResultActions match(String auth, long id, long paymentId) throws Exception {
        return mvc.perform(put("/api/reconciliation/" + id + "/match").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"paymentId\":" + paymentId + "}"));
    }

    private long payment(String ref, String amount, Payment.Method method) {
        var p = new Payment();
        p.reference = ref; p.saleId = 1L; p.amount = new BigDecimal(amount); p.method = method;
        p.recordedAt = Instant.now(); p.recordedBy = "admin";
        return payments.saveAndFlush(p).id;
    }

    private String login() throws Exception {
        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"OnlyReconciliationTestPassword\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return "Bearer " + mapper.readTree(response).path("token").asText();
    }

    private static MockMultipartFile csv(String rows) {
        return new MockMultipartFile("file", "bank.csv", "text/csv",
                ("reference,credit_date,amount\n" + rows).getBytes(StandardCharsets.UTF_8));
    }
}
