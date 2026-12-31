package io.yunxi.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ApplicationRegistrationRequestTest {

    @Test
    void pendingRequestCarriesNoTenantAndNoCredential() {
        ApplicationRegistrationRequest request = ApplicationRegistrationRequest.pending(
                "req-1", "partner-crm", "CRM 接入", "ops@partner.example", "对话集成");
        assertEquals("req-1", request.requestId());
        assertEquals("partner-crm", request.appId());
        assertEquals(ApplicationRegistrationStatus.PENDING, request.status());
        assertNull(request.tenantId());
        assertNull(request.decisionAt());
        assertNotNull(request.createdAt());
    }

    @Test
    void approveBindsTenantAndRejectsDuplicateDecision() {
        ApplicationRegistrationRequest request = ApplicationRegistrationRequest.pending(
                "req-1", "partner-crm", "CRM 接入", "ops@partner.example", "对话集成");
        ApplicationRegistrationRequest approved = request.withApproved("tenant-a");
        assertEquals(ApplicationRegistrationStatus.APPROVED, approved.status());
        assertEquals("tenant-a", approved.tenantId());
        assertNotNull(approved.decisionAt());
        assertThrows(IllegalStateException.class, () -> approved.withApproved("tenant-b"));
        assertThrows(IllegalStateException.class, () -> approved.withRejected("duplicate"));
    }

    @Test
    void rejectIsTerminalAndPreservesReason() {
        ApplicationRegistrationRequest request = ApplicationRegistrationRequest.pending(
                "req-1", "partner-crm", "CRM 接入", "ops@partner.example", "对话集成");
        ApplicationRegistrationRequest rejected = request.withRejected("信息不完整");
        assertEquals(ApplicationRegistrationStatus.REJECTED, rejected.status());
        assertEquals("信息不完整", rejected.decisionReason());
        assertNull(rejected.tenantId());
        assertThrows(IllegalStateException.class, () -> rejected.withApproved("tenant-a"));
    }

    @Test
    void claimTokenIsSingleUseAndExpires() {
        String expiresAt = Instant.now().plusSeconds(600).toString();
        ApplicationClaimToken token = ApplicationClaimToken.issued("req-1", "hash-value", expiresAt);
        assertFalse(token.consumed());
        assertFalse(token.isExpired(Instant.now()));
        ApplicationClaimToken used = token.consume();
        assertTrue(used.consumed());
        assertNotNull(used.consumedAt());
        assertThrows(IllegalStateException.class, used::consume);
        ApplicationClaimToken expired = ApplicationClaimToken.issued(
                "req-1", "hash-value", Instant.now().minusSeconds(1).toString());
        assertTrue(expired.isExpired(Instant.now()));
    }
}
