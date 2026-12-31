package io.yunxi.app.tenant;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.model.ChatUsage;
import io.yunxi.app.billing.PriceService;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.OrgQuotaConfig;
import io.yunxi.definition.QuotaType;
import io.yunxi.definition.TenantQuotaConfig;
import io.yunxi.definition.UserQuotaConfig;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.QuotaExceededException;
import io.yunxi.runtime.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TenantQuotaMiddlewareTest {

    @Mock
    StringRedisTemplate redis;
    @Mock
    ValueOperations<String, String> valueOps;
    @Mock
    ObjectProvider<StringRedisTemplate> redisProvider;
    @Mock
    ObjectProvider<PriceService> priceServiceProvider;
    @Mock
    PriceService priceService;
    @Mock
    ConfigCenter configCenter;
    @Mock
    Agent agent;
    @Mock
    RuntimeContext ctx;
    @Mock
    AgentInput input;

    private TenantQuotaMiddleware middleware(Long redisCount, Long tokenCount) {
        when(redisProvider.getIfAvailable()).thenReturn(redis);
        when(redis.execute(any(), anyList())).thenReturn(redisCount);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(any())).thenReturn(tokenCount == null ? null : String.valueOf(tokenCount));
        when(priceServiceProvider.getIfAvailable()).thenReturn(null);
        return new TenantQuotaMiddleware(configCenter, redisProvider, priceServiceProvider);
    }

    /** 金额桶用例装配：预留 / 结算走三参 execute 脚本调用，返回 INCRBY 后的新值。 */
    private TenantQuotaMiddleware costMiddleware(Long reserveAfter, Long tokenCount) {
        when(redisProvider.getIfAvailable()).thenReturn(redis);
        when(redis.execute(any(), anyList(), any())).thenReturn(reserveAfter);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(any())).thenReturn(tokenCount == null ? null : String.valueOf(tokenCount));
        when(priceServiceProvider.getIfAvailable()).thenReturn(priceService);
        return new TenantQuotaMiddleware(configCenter, redisProvider, priceServiceProvider);
    }

    private void stubCallCost(long micros) {
        when(priceService.resolveCostMicros(eq("t1"), any(), anyLong(), anyLong(), any())).thenReturn(micros);
    }

    private void tenantQuota(TenantQuotaConfig config) {
        when(configCenter.getTenantQuotaConfig("t1")).thenReturn(Optional.ofNullable(config));
    }

    private void bindIdentity(String userId) {
        InvocationContext.attach(new InvocationContext("t1",
                io.yunxi.definition.TenantStatus.ACTIVE, userId, null, null, null));
    }

    private List<AgentEvent> run(TenantQuotaMiddleware m, Flux<AgentEvent> downstream) {
        Function<AgentInput, Flux<AgentEvent>> next = i -> downstream;
        return m.onAgent(agent, ctx, input, next).collectList().block();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void decrScriptNeverLeavesNegativeConcurrentKey() {
        // 回归：并发 key 在 Agent 运行超过 TTL（3600s）后过期，DECR 对不存在的 key
        // 会创建负值且无 TTL，导致后续 INCR 得 0/-1，配额永久失效。
        // 修复脚本必须在减到 ≤0 时删除 key，保证并发计数永不为负。
        String script = TenantQuotaMiddleware.decrementScript();
        assertThat(script).contains("decr");
        assertThat(script).contains("del");
        assertThat(script).contains("<= 0");
    }

    @Test
    void overDailyRequestLimit_throws() {
        tenantQuota(new TenantQuotaConfig("t1", 10L, null, null, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(100L, null);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.DAILY_REQUEST));
    }

    @Test
    void underDailyRequestLimit_passes() {
        tenantQuota(new TenantQuotaConfig("t1", 10L, null, null, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(5L, null);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
    }

    @Test
    void overConcurrentSessionLimit_throws() {
        tenantQuota(new TenantQuotaConfig("t1", null, 2L, null, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(5L, null);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.CONCURRENT_SESSION));
        verify(redis, atLeast(1)).execute(any(), anyList());
    }

    @Test
    void underConcurrentSessionLimit_passesAndReleases() {
        tenantQuota(new TenantQuotaConfig("t1", null, 2L, null, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(1L, null);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(redis, atLeast(2)).execute(any(), anyList());
    }

    @Test
    void noQuotaConfigured_failOpen() {
        tenantQuota(null);
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(999L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(redis, never()).execute(any(), anyList());
    }

    @Test
    void allNullQuotaFields_failOpen() {
        // 字段全空的覆盖记录等价于不限额：不计数、不读 Redis。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(999L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(redis, never()).execute(any(), anyList());
    }

    @Test
    void nullTenant_failOpen() {
        tenantQuota(new TenantQuotaConfig("t1", 1L, 1L, null, null, null, null));
        TenantQuotaMiddleware m = middleware(999L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(redis, never()).execute(any(), anyList());
    }

    @Test
    void redisUnavailable_failOpen() {
        tenantQuota(new TenantQuotaConfig("t1", 1L, 1L, null, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        when(redisProvider.getIfAvailable()).thenReturn(null);
        TenantQuotaMiddleware m = new TenantQuotaMiddleware(configCenter, redisProvider, priceServiceProvider);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
    }

    @Test
    void overTenantDailyTokenLimit_throws() {
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, 1000L, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        // 已累计 1000 tokens，达到限值即拒绝（软限额：当次调用尚未计入）。
        TenantQuotaMiddleware m = middleware(0L, 1000L);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.DAILY_TOKEN));
    }

    @Test
    void underTenantDailyTokenLimit_passesAndMeters() {
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, 1000L, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(0L, 500L);
        AgentEvent plain = mock(AgentEvent.class);
        ModelCallEndEvent end = new ModelCallEndEvent("r1", new ChatUsage(120, 80, 0.0));
        assertThat(run(m, Flux.just(plain, end))).hasSize(2);
        // 计量发生在事件流的模型调用终点：tenant token 键收到 200 增量（plain 事件不计量）。
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redis, atLeast(1)).execute(any(), keys.capture(), eq("200"));
        assertThat(keys.getAllValues().stream()
                .flatMap(List::stream)
                .anyMatch(k -> k.equals("yunxi:tenant-quota:t1:tokens:daily"))).isTrue();
    }

    @Test
    void overUserDailyTokenLimit_throws() {
        tenantQuota(null);
        when(configCenter.getUserQuotaConfig("t1", "u1"))
                .thenReturn(Optional.of(new UserQuotaConfig("t1", "u1", 300L, null)));
        bindIdentity("u1");
        TenantQuotaMiddleware m = middleware(0L, 300L);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.DAILY_TOKEN));
    }

    @Test
    void underUserDailyTokenLimit_passesAndMetersUserKey() {
        tenantQuota(null);
        when(configCenter.getUserQuotaConfig("t1", "u1"))
                .thenReturn(Optional.of(new UserQuotaConfig("t1", "u1", 1000L, null)));
        bindIdentity("u1");
        TenantQuotaMiddleware m = middleware(0L, 10L);
        ModelCallEndEvent end = new ModelCallEndEvent("r1", new ChatUsage(30, 70, 0.0));
        assertThat(run(m, Flux.just(end))).hasSize(1);
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redis, atLeast(1)).execute(any(), keys.capture(), eq("100"));
        assertThat(keys.getAllValues().stream()
                .flatMap(List::stream)
                .anyMatch(k -> k.equals("yunxi:tenant-quota:t1:user:u1:tokens:daily"))).isTrue();
        // 租户 token 限额未配置 → 不做租户计量。
        assertThat(keys.getAllValues().stream()
                .flatMap(List::stream)
                .noneMatch(k -> k.equals("yunxi:tenant-quota:t1:tokens:daily"))).isTrue();
    }

    @Test
    void userQuotaConfiguredButNoUserIdentity_userDimensionSkipped() {
        tenantQuota(null);
        when(configCenter.getUserQuotaConfig("t1", "u1"))
                .thenReturn(Optional.of(new UserQuotaConfig("t1", "u1", 1L, null)));
        // 未绑定用户身份（InvocationContext 为 null）→ 用户维度不可归因，fail-open。
        TenantQuotaMiddleware m = middleware(0L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(configCenter, never()).getUserQuotaConfig(any(), any());
    }

    private void bindScopedIdentity(String userId, String orgId) {
        InvocationContext.attach(new InvocationContext("t1",
                io.yunxi.definition.TenantStatus.ACTIVE, userId, null, null,
                InvocationContext.scopeClaims(orgId, null)));
    }

    @Test
    void overOrgDailyRequestLimit_throwsWithOrgType() {
        tenantQuota(null);
        when(configCenter.getOrgQuotaConfig("t1", "org-1"))
                .thenReturn(Optional.of(new OrgQuotaConfig("t1", "org-1", 10L, null, null)));
        bindScopedIdentity("u1", "org-1");
        TenantQuotaMiddleware m = middleware(100L, null);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> {
                    assertThat(((QuotaExceededException) e).getType())
                            .isEqualTo(QuotaType.ORG_DAILY_REQUEST);
                    assertThat(((QuotaExceededException) e).getScopeId()).isEqualTo("org-1");
                });
    }

    @Test
    void twoUsersSameOrg_meterToSingleOrgBucketKey() {
        // 机构聚合桶：两用户同机构，token 增量累加到同一个 org 键（不含 userId）。
        tenantQuota(null);
        when(configCenter.getOrgQuotaConfig("t1", "org-1"))
                .thenReturn(Optional.of(new OrgQuotaConfig("t1", "org-1", null, 1000L, null)));
        TenantQuotaMiddleware m = middleware(0L, 0L);
        ModelCallEndEvent end = new ModelCallEndEvent("r1", new ChatUsage(120, 80, 0.0));

        bindScopedIdentity("u1", "org-1");
        assertThat(run(m, Flux.just(end))).hasSize(1);
        bindScopedIdentity("u2", "org-1");
        assertThat(run(m, Flux.just(end))).hasSize(1);

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redis, atLeast(2)).execute(any(), keys.capture(), eq("200"));
        List<String> allKeys = keys.getAllValues().stream().flatMap(List::stream).toList();
        String orgKey = "yunxi:tenant-quota:t1:org:org-1:tokens:daily";
        assertThat(allKeys).filteredOn(orgKey::equals)
                .as("两用户的 token 都写到同一个机构桶键")
                .hasSize(2);
        assertThat(allKeys.stream().filter(k -> k.contains(":org:org-1:")).toList())
                .allMatch(k -> !k.contains(":user:"), "机构桶键不含 userId 维度");
    }

    @Test
    void overOrgDailyTokenLimit_throws() {
        tenantQuota(null);
        when(configCenter.getOrgQuotaConfig("t1", "org-1"))
                .thenReturn(Optional.of(new OrgQuotaConfig("t1", "org-1", null, 1000L, null)));
        bindScopedIdentity("u1", "org-1");
        TenantQuotaMiddleware m = middleware(0L, 1000L);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.ORG_DAILY_TOKEN));
    }

    @Test
    void noOrgScope_orgDimensionSkipped() {
        tenantQuota(null);
        TenantQuotaMiddleware m = middleware(0L, 999L);
        bindIdentity("u1");
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(configCenter, never()).getOrgQuotaConfig(any(), any());
    }

    @Test
    void orgConfiguredButNoScope_orgDimensionSkipped() {
        tenantQuota(null);
        when(configCenter.getOrgQuotaConfig("t1", "org-1"))
                .thenReturn(Optional.of(new OrgQuotaConfig("t1", "org-1", 10L, 1000L, null)));
        bindIdentity("u1"); // 无 org scope
        TenantQuotaMiddleware m = middleware(0L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(configCenter, never()).getOrgQuotaConfig(any(), any());
    }

    // ---------- 每日金额强限额（预留-结算） ----------

    @Test
    void overTenantDailyCostLimit_throwsAndRollsBackReserve() {
        // 预留后 1_000_100 微元 > 100 微元限值 → 拒绝且回退预留额（默认预留 1_000_000 微元）。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null, 100L, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = costMiddleware(1_000_100L, null);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.DAILY_COST));
        verify(redis, atLeast(1)).execute(any(), anyList(), eq("-1000000"));
    }

    @Test
    void underTenantDailyCostLimit_settlesActualCostOnFinish() {
        // 预留后 500_000 < 600_000 限值 → 放行；调用结束按实际金额 10_976 微元
        // 结算差额 10_976 − 1_000_000 = −989_024，写入租户金额桶。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null, 600_000L, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = costMiddleware(500_000L, null);
        stubCallCost(10_976L);
        ModelCallEndEvent end = new ModelCallEndEvent("r1", new ChatUsage(120, 80, 0.0));
        assertThat(run(m, Flux.just(end))).hasSize(1);
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redis, atLeast(1)).execute(any(), keys.capture(), eq("-989024"));
        assertThat(keys.getAllValues().stream()
                .flatMap(List::stream)
                .anyMatch(k -> k.equals("yunxi:tenant-quota:t1:cost:daily"))).isTrue();
    }

    @Test
    void zeroTokenCall_stillSettlesCallBasedCost() {
        // 按次计价时零 token 调用仍有金额（4 元/千次 = 4000 微元），不能因 token 增量为 0 跳过结算；
        // 默认预留 1_000_000 微元，结算差额 4_000 − 1_000_000 = −996_000。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null, 600_000L, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = costMiddleware(500_000L, null);
        when(priceService.resolveCostMicros(eq("t1"), any(), eq(0L), eq(0L), any())).thenReturn(4_000L);
        ModelCallEndEvent end = new ModelCallEndEvent("r0", new ChatUsage(0, 0, 0.0));
        assertThat(run(m, Flux.just(end))).hasSize(1);
        verify(redis, atLeast(1)).execute(any(), anyList(), eq("-996000"));
    }

    @Test
    void multipleModelCalls_accumulateThenSettleOnce() {
        // 单次 Agent 调用的多个模型调用事件：金额累计后统一结算一次（两个事件 10_976 + 6_880 微元）。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null, 600_000L, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = costMiddleware(500_000L, null);
        when(priceService.resolveCostMicros(eq("t1"), any(), eq(120L), eq(80L), any())).thenReturn(10_976L);
        when(priceService.resolveCostMicros(eq("t1"), any(), eq(100L), eq(50L), any())).thenReturn(6_880L);
        ModelCallEndEvent first = new ModelCallEndEvent("r1", new ChatUsage(120, 80, 0.0));
        ModelCallEndEvent second = new ModelCallEndEvent("r2", new ChatUsage(100, 50, 0.0));
        assertThat(run(m, Flux.just(first, second))).hasSize(2);
        // 结算总额 17_856 − 预留 1_000_000 = −982_144，且只结算一次。
        verify(redis, org.mockito.Mockito.times(1)).execute(any(), anyList(), eq("-982144"));
    }

    @Test
    void customCostReserve_usedForBothReserveAndSettlement() {
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null, 100_000L, 1_000L));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = costMiddleware(1_100L, null);
        stubCallCost(10_976L);
        ModelCallEndEvent end = new ModelCallEndEvent("r1", new ChatUsage(120, 80, 0.0));
        assertThat(run(m, Flux.just(end))).hasSize(1);
        // 预留 1_000（放行：1_100 < 100_000），结算差额 10_976 − 1_000 = 9_976（正修正）。
        verify(redis, atLeast(1)).execute(any(), anyList(), eq("9976"));
    }

    @Test
    void overUserDailyCostLimit_throws() {
        tenantQuota(null);
        when(configCenter.getUserQuotaConfig("t1", "u1"))
                .thenReturn(Optional.of(new UserQuotaConfig("t1", "u1", null, 100L)));
        bindIdentity("u1");
        TenantQuotaMiddleware m = costMiddleware(1_000_100L, null);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.DAILY_COST));
    }

    @Test
    void overOrgDailyCostLimit_throwsWithScopeId() {
        tenantQuota(null);
        when(configCenter.getOrgQuotaConfig("t1", "org-1"))
                .thenReturn(Optional.of(new OrgQuotaConfig("t1", "org-1", null, null, 100L)));
        bindScopedIdentity("u1", "org-1");
        TenantQuotaMiddleware m = costMiddleware(1_000_100L, null);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> {
                    assertThat(((QuotaExceededException) e).getType()).isEqualTo(QuotaType.ORG_DAILY_COST);
                    assertThat(((QuotaExceededException) e).getScopeId()).isEqualTo("org-1");
                });
    }

    @Test
    void priceServiceUnavailable_reserveStillGatedAndSettlesZero() {
        // 价目服务缺失：预留闸门仍生效（预留不依赖价目），结算按实际金额 0 修正（纯回退预留）。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null, 600_000L, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = costMiddleware(500_000L, null);
        when(priceServiceProvider.getIfAvailable()).thenReturn(null);
        ModelCallEndEvent end = new ModelCallEndEvent("r1", new ChatUsage(120, 80, 0.0));
        assertThat(run(m, Flux.just(end))).hasSize(1);
        verify(redis, atLeast(1)).execute(any(), anyList(), eq("-1000000"));
    }

    @Test
    void noCostConfigured_noCostBucketTouched() {
        // 只配 token 限额：金额桶不做预留、不做结算。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, 1000L, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = costMiddleware(500_000L, 500L);
        ModelCallEndEvent end = new ModelCallEndEvent("r1", new ChatUsage(120, 80, 0.0));
        assertThat(run(m, Flux.just(end))).hasSize(1);
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redis, atLeast(1)).execute(any(), keys.capture(), any());
        assertThat(keys.getAllValues().stream()
                .flatMap(List::stream)
                .noneMatch(k -> k.contains(":cost:daily"))).isTrue();
    }
}
