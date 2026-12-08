package io.yunxi.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 配置平面身份绑定资产契约：写入覆盖（最新胜出）、按渠道原始键读取、全量列示、移除，
 * 以及非法字段拒绝。覆盖 {@link InMemoryConfigCenter}（生产语义由 MySQL 后端同契约测试兜底）。
 */
class IdentityLinkConfigCenterTest {

    private InMemoryConfigCenter center;

    @BeforeEach
    void setUp() {
        center = new InMemoryConfigCenter();
    }

    @Test
    void registerIdentityLink_persistsAndReadsBackByExternalKey() {
        center.registerIdentityLink(link("t1", "dingtalk", "wx-user-1", "user-001"));

        Optional<IdentityLink> found = center.getIdentityLink("t1", "dingtalk", "wx-user-1");
        assertTrue(found.isPresent());
        assertEquals("user-001", found.get().canonicalUserId());
        assertEquals(IdentityLinkStatus.ACTIVE, found.get().status());
    }

    @Test
    void registerIdentityLink_onDuplicate_latestWins() {
        center.registerIdentityLink(link("t1", "dingtalk", "wx-user-1", "user-001"));
        center.registerIdentityLink(link("t1", "dingtalk", "wx-user-1", "user-002", 2));

        assertEquals("user-002", center.getIdentityLink("t1", "dingtalk", "wx-user-1")
                .orElseThrow().canonicalUserId());
        assertEquals(1, center.listIdentityLinks().size(), "同键重复写入必须覆盖，不产生两行");
    }

    @Test
    void getIdentityLink_unknownKey_returnsEmpty() {
        assertEquals(Optional.empty(), center.getIdentityLink("t1", "dingtalk", "nobody"));
    }

    @Test
    void getIdentityLink_sameExternalKeyDifferentTenantsAreIndependent() {
        center.registerIdentityLink(link("t1", "dingtalk", "wx-user-1", "user-001"));
        center.registerIdentityLink(link("t2", "dingtalk", "wx-user-1", "user-002"));

        assertEquals("user-001", center.getIdentityLink("t1", "dingtalk", "wx-user-1")
                .orElseThrow().canonicalUserId());
        assertEquals("user-002", center.getIdentityLink("t2", "dingtalk", "wx-user-1")
                .orElseThrow().canonicalUserId());
    }

    @Test
    void listIdentityLinks_returnsImmutableSnapshot() {
        center.registerIdentityLink(link("t1", "dingtalk", "u1", "user-001"));
        center.registerIdentityLink(link("t1", "wecom", "u2", "user-002"));

        List<IdentityLink> links = center.listIdentityLinks();
        assertEquals(2, links.size());
        assertThrows(UnsupportedOperationException.class, () -> links.add(links.get(0)));
    }

    @Test
    void removeIdentityLink_deletesBinding() {
        center.registerIdentityLink(link("t1", "dingtalk", "u1", "user-001"));

        center.removeIdentityLink("t1", "dingtalk", "u1");

        assertEquals(Optional.empty(), center.getIdentityLink("t1", "dingtalk", "u1"));
        assertEquals(0, center.listIdentityLinks().size());
    }

    @Test
    void disabledStatus_isPreservedThroughRoundTrip() {
        center.registerIdentityLink(
                link("t1", "dingtalk", "u1", "user-001").withStatus(IdentityLinkStatus.DISABLED));

        assertEquals(IdentityLinkStatus.DISABLED,
                center.getIdentityLink("t1", "dingtalk", "u1").orElseThrow().status());
    }

    @Test
    void identityLink_rejectsBlankCoreFields() {
        assertThrows(IllegalArgumentException.class,
                () -> new IdentityLink(" ", "dingtalk", "u1", "user-001",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));
        assertThrows(IllegalArgumentException.class,
                () -> new IdentityLink("t1", "dingtalk", "u1", " ",
                        IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", 1));
    }

    @Test
    void itemId_isTenantChannelExternalKeyComposite() {
        assertEquals("t1:dingtalk:u1", link("t1", "dingtalk", "u1", "user-001").itemId());
        assertFalse(center.getIdentityLink("t1", "dingtalk", "u1").isPresent());
    }

    private static IdentityLink link(String tenantId, String channel, String externalKey,
            String canonicalUserId) {
        return link(tenantId, channel, externalKey, canonicalUserId, 1);
    }

    private static IdentityLink link(String tenantId, String channel, String externalKey,
            String canonicalUserId, long version) {
        return new IdentityLink(tenantId, channel, externalKey, canonicalUserId,
                IdentityLinkStatus.ACTIVE, "2026-12-03T00:00:00Z", version);
    }
}
