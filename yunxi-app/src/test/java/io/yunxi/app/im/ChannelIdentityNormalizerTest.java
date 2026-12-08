package io.yunxi.app.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 渠道身份归一器行为契约：治理范围判定、ACTIVE 绑定归一、原键回溯属性、
 * 已归一身份幂等重放、DISABLED 视为未绑定、strict fail-closed 拒绝 + 审计、
 * fallback 透传、未治理渠道零改动。
 */
class ChannelIdentityNormalizerTest {

    private static final String TENANT = "t1";
    private static final String CHANNEL = "dingtalk";

    private InMemoryConfigCenter configCenter;
    private AuditSink auditSink;

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        auditSink = mock(AuditSink.class);
    }

    private ChannelIdentityNormalizer strictNormalizer() {
        return new ChannelIdentityNormalizer(configCenter,
                Map.of(CHANNEL, TENANT), false, auditSink);
    }

    private ChannelIdentityNormalizer fallbackNormalizer() {
        return new ChannelIdentityNormalizer(configCenter,
                Map.of(CHANNEL, TENANT), true, auditSink);
    }

    private static MsgContext msg(String channel, String userId) {
        return new MsgContext(channel, null, "room-1", null, null, Map.of())
                .withUserId(userId);
    }

    @Test
    void governs_trueWhenChannelMapped() {
        assertTrue(strictNormalizer().governs(CHANNEL));
        assertFalse(strictNormalizer().governs("chatui"));
    }

    @Test
    void activeBinding_normalizesUserIdToCanonical() {
        configCenter.registerIdentityLink(
                new IdentityLink(TENANT, CHANNEL, "wx-1", "user-001",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));

        ChannelIdentityNormalizer.Normalized n = strictNormalizer()
                .normalize(msg(CHANNEL, "wx-1"), null);

        assertEquals("user-001", n.context().userId(), "入站身份必须归一到平台统一身份");
        assertEquals("room-1", n.context().room(), "会话路由字段不得被改写");
        assertNull(n.context().group());
    }

    @Test
    void activeBinding_writesOriginalKeyAndTenantIntoCallerRuntimeContext() {
        configCenter.registerIdentityLink(
                new IdentityLink(TENANT, CHANNEL, "wx-1", "user-001",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));

        RuntimeContext caller = RuntimeContext.builder().put("k", "v").build();
        ChannelIdentityNormalizer.Normalized n = strictNormalizer()
                .normalize(msg(CHANNEL, "wx-1"), caller);

        assertEquals("wx-1", n.callerContext().get(ChannelIdentityNormalizer.ATTR_EXTERNAL_USER_KEY),
                "渠道原始键必须保底写入调用方 RuntimeContext");
        assertEquals(TENANT, n.callerContext().get(ChannelIdentityNormalizer.ATTR_IDENTITY_TENANT_ID));
        assertEquals("v", n.callerContext().get("k"), "调用方既有属性不得丢失");
    }

    @Test
    void canonicalUserIdReplay_passesThroughUntouched() {
        configCenter.registerIdentityLink(
                new IdentityLink(TENANT, CHANNEL, "wx-1", "user-001",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));

        MsgContext alreadyCanonical = msg(CHANNEL, "user-001");
        ChannelIdentityNormalizer.Normalized n = strictNormalizer()
                .normalize(alreadyCanonical, null);

        assertSame(alreadyCanonical, n.context(), "已归一身份（主动播报回放等）必须原样透传");
        assertEquals(TENANT, n.callerContext().get(ChannelIdentityNormalizer.ATTR_IDENTITY_TENANT_ID),
                "已归一重放虽不改写 userId，但仍须写入归属租户，否则下游授权 fail-open 绕过");
    }

    @Test
    void unboundUser_strictMode_rejectsAndAudits() {
        ChannelIdentityNormalizer normalizer = strictNormalizer();

        IdentityUnboundException ex = assertThrows(IdentityUnboundException.class,
                () -> normalizer.normalize(msg(CHANNEL, "stranger"), null));

        assertEquals(TENANT, ex.tenantId());
        assertEquals(CHANNEL, ex.channel());
        assertEquals("stranger", ex.externalUserKey());
        org.mockito.Mockito.verify(auditSink)
                .emit(org.mockito.ArgumentMatchers.argThat(e ->
                        ChannelIdentityNormalizer.AUDIT_UNBOUND.equals(e.type())));
    }

    @Test
    void unboundUser_fallbackMode_passesThroughWithOriginalIdentity() {
        ChannelIdentityNormalizer.Normalized n = fallbackNormalizer()
                .normalize(msg(CHANNEL, "stranger"), null);

        assertEquals("stranger", n.context().userId());
        verifyNoInteractions(auditSink);
    }

    @Test
    void disabledBinding_treatedAsUnbound_strictModeRejects() {
        configCenter.registerIdentityLink(
                new IdentityLink(TENANT, CHANNEL, "wx-1", "user-001",
                        IdentityLinkStatus.DISABLED, "2026-12-03T00:00:00Z", 1));

        assertThrows(IdentityUnboundException.class,
                () -> strictNormalizer().normalize(msg(CHANNEL, "wx-1"), null));
    }

    @Test
    void blankUserId_passesThrough_withoutLookup() {
        MsgContext announce = msg(CHANNEL, null);
        ChannelIdentityNormalizer.Normalized n = strictNormalizer().normalize(announce, null);
        assertSame(announce, n.context(), "无 userId 的主动播报/announce 调用不做归一");
        verifyNoInteractions(auditSink);
    }

    @Test
    void ungovernedChannel_passesThrough_withoutLookup() {
        MsgContext web = msg("chatui", "wx-1");
        ChannelIdentityNormalizer.Normalized n = strictNormalizer().normalize(web, null);
        assertSame(web, n.context(), "不在治理映射内的渠道零改动");
        verifyNoInteractions(auditSink);
    }

    @Test
    void bindingLookup_scopesByTenantAndChannel() {
        configCenter.registerIdentityLink(
                new IdentityLink("t2", CHANNEL, "wx-1", "user-002",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));

        assertThrows(IdentityUnboundException.class,
                () -> strictNormalizer().normalize(msg(CHANNEL, "wx-1"), null),
                "t2 的绑定不得服务 t1 的消息");
    }
}
