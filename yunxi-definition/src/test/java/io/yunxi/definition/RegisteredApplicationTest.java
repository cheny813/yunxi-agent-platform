package io.yunxi.definition;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RegisteredApplicationTest {

    @Test
    void endUserAssertionCapabilityDefaultsClosed() {
        RegisteredApplication app = RegisteredApplication.active("app-a", "tenant-1");
        assertFalse(app.endUserAssertionEnabled());
    }

    @Test
    void endUserAssertionCapabilityCanBeEnabledWithoutLosingOtherFields() {
        RegisteredApplication app = RegisteredApplication.active("app-a", "tenant-1", "display")
                .withEndUserAssertion(true);
        assertTrue(app.endUserAssertionEnabled());
        assertTrue(app.status() == ApplicationStatus.ACTIVE);
        assertTrue("tenant-1".equals(app.tenantId()));
        assertTrue("display".equals(app.displayName()));
    }

    @Test
    void statusTransitionPreservesCapability() {
        RegisteredApplication app = RegisteredApplication.active("app-a", "tenant-1")
                .withEndUserAssertion(true)
                .withStatus(ApplicationStatus.SUSPENDED);
        assertTrue(app.endUserAssertionEnabled());
    }
}
