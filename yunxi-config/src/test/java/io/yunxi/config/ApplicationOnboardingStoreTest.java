package io.yunxi.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.ApplicationClaimToken;
import io.yunxi.definition.ApplicationRegistrationRequest;
import io.yunxi.definition.ApplicationRegistrationStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ApplicationOnboardingStoreTest {

    @Test
    void requestInsertIsAtomicAndStatusTransitionIsConditional() {
        InMemoryConfigCenter store = new InMemoryConfigCenter();
        ApplicationRegistrationRequest pending = ApplicationRegistrationRequest.pending(
                "req-1", "partner-crm", "CRM", "ops@partner.example", "integration");
        assertTrue(store.insertRequestIfAbsent(pending));
        assertFalse(store.insertRequestIfAbsent(pending));
        assertEquals(List.of(pending), store.listRequests());

        ApplicationRegistrationRequest approved = pending.withApproved("tenant-a");
        assertTrue(store.compareAndSetRequestStatus(
                "req-1", ApplicationRegistrationStatus.PENDING, approved));
        assertFalse(store.compareAndSetRequestStatus(
                "req-1", ApplicationRegistrationStatus.PENDING, pending.withApproved("tenant-b")));
        assertEquals(Optional.of(approved), store.getRequest("req-1"));
    }

    @Test
    void claimTokenCanBeConsumedOnlyOnce() {
        InMemoryConfigCenter store = new InMemoryConfigCenter();
        String expiresAt = Instant.now().plusSeconds(600).toString();
        ApplicationClaimToken token = ApplicationClaimToken.issued("req-1", "hash-value", expiresAt);
        store.saveClaimToken(token);
        assertEquals(Optional.of(token), store.getClaimToken("req-1"));
        assertTrue(store.consumeClaimToken("req-1", "hash-value"));
        assertFalse(store.consumeClaimToken("req-1", "hash-value"));
        assertFalse(store.consumeClaimToken("req-1", "wrong-hash"));
        assertTrue(store.getClaimToken("req-1").orElseThrow().consumed());
    }
}
