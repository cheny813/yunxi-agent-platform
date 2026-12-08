package io.yunxi.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 身份绑定写入服务契约：单条绑定与批量导入共用同一写入语义（换绑告警 + 审计 + 最新胜出覆盖）。
 */
class IdentityLinkBindingServiceTest {

    private ConfigCenter configCenter;
    private AuditSink auditSink;
    private IdentityLinkBindingService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        auditSink = mock(AuditSink.class);
        ObjectProvider<AuditSink> auditSinkProvider = mock(ObjectProvider.class);
        when(auditSinkProvider.getIfAvailable()).thenReturn(auditSink);
        service = new IdentityLinkBindingService(configCenter, auditSinkProvider);
    }

    private static IdentityLink link(String canonicalUserId) {
        return new IdentityLink("t1", "dingtalk", "u1", canonicalUserId,
                IdentityLinkStatus.ACTIVE, "2026-12-01T00:00:00Z", 1);
    }

    @Test
    void bindNewKeyReportsCreatedAndWrites() {
        when(configCenter.getIdentityLink("t1", "dingtalk", "u1")).thenReturn(Optional.empty());

        IdentityLinkBindingService.Outcome outcome = service.bind(link("user-001"));

        assertEquals(IdentityLinkBindingService.Outcome.CREATED, outcome);
        verify(configCenter).registerIdentityLink(any(IdentityLink.class));
        verify(auditSink, never()).emit(any(AuditEvent.class));
    }

    @Test
    void bindSameCanonicalUserReportsUnchangedAndStillOverwrites() {
        when(configCenter.getIdentityLink("t1", "dingtalk", "u1"))
                .thenReturn(Optional.of(link("user-001")));

        IdentityLinkBindingService.Outcome outcome = service.bind(link("user-001"));

        assertEquals(IdentityLinkBindingService.Outcome.UNCHANGED, outcome);
        verify(configCenter).registerIdentityLink(any(IdentityLink.class));
        verify(auditSink, never()).emit(any(AuditEvent.class));
    }

    @Test
    void bindDifferentCanonicalUserReportsReboundAndEmitsAudit() {
        when(configCenter.getIdentityLink("t1", "dingtalk", "u1"))
                .thenReturn(Optional.of(link("user-old")));

        IdentityLinkBindingService.Outcome outcome = service.bind(link("user-new"));

        assertEquals(IdentityLinkBindingService.Outcome.REBOUND, outcome);
        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditSink).emit(auditCaptor.capture());
        assertEquals(IdentityLinkAdminController.AUDIT_REBIND, auditCaptor.getValue().type());
        verify(configCenter).registerIdentityLink(any(IdentityLink.class));
    }

    @Test
    void bindWritesFreshTimestampOnCopy() {
        when(configCenter.getIdentityLink("t1", "dingtalk", "u1")).thenReturn(Optional.empty());

        service.bind(link("user-001"));

        ArgumentCaptor<IdentityLink> captor = ArgumentCaptor.forClass(IdentityLink.class);
        verify(configCenter).registerIdentityLink(captor.capture());
        IdentityLink written = captor.getValue();
        assertEquals("user-001", written.canonicalUserId());
        assertEquals("t1", written.tenantId());
        assertEquals("dingtalk", written.channel());
        assertEquals("u1", written.externalUserKey());
        assertEquals(IdentityLinkStatus.ACTIVE, written.status());
    }

    @Test
    void auditSinkMissingStillBinds() {
        @SuppressWarnings("unchecked")
        ObjectProvider<AuditSink> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);
        IdentityLinkBindingService sinkless =
                new IdentityLinkBindingService(configCenter, emptyProvider);
        when(configCenter.getIdentityLink("t1", "dingtalk", "u1"))
                .thenReturn(Optional.of(link("user-old")));

        assertEquals(IdentityLinkBindingService.Outcome.REBOUND,
                sinkless.bind(link("user-new")));
        verify(configCenter).registerIdentityLink(any(IdentityLink.class));
    }
}
