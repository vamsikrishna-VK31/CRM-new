package com.crmnew.notifications;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationSandboxDisabledTest {
    @Test void disabledWorkspaceDoesNotReadOrWriteItsLedger() {
        var ledger = mock(SandboxDeliveries.class);
        var transactions = mock(PlatformTransactionManager.class);
        var sandbox = new NotificationSandbox(false, ledger, null, transactions);
        assertThat(sandbox.workspace().enabled()).isFalse();
        assertThat(sandbox.workspace().messages()).isEmpty();
        var id = UUID.randomUUID();
        var notice = new NotificationSandbox.TestNotice(id, SandboxDelivery.Channel.SMS, SandboxDelivery.Scenario.DELIVER);
        assertThatThrownBy(() -> sandbox.record(notice, "admin")).isInstanceOfSatisfying(ResponseStatusException.class,
            failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> sandbox.retry(id, "admin")).isInstanceOfSatisfying(ResponseStatusException.class,
            failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(ledger, transactions);
    }
}
