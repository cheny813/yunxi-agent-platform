package io.yunxi.app.tenant;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.model.ChatUsage;
import io.yunxi.config.ConfigCenter;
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
        return new TenantQuotaMiddleware(configCenter, redisProvider);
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
        tenantQuota(new TenantQuotaConfig("t1", 10L, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(100L, null);
        assertThatThrownBy(() -> m.onAgent(agent, ctx, input, i -> Flux.empty()))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(e -> assertThat(((QuotaExceededException) e).getType())
                        .isEqualTo(QuotaType.DAILY_REQUEST));
    }

    @Test
    void underDailyRequestLimit_passes() {
        tenantQuota(new TenantQuotaConfig("t1", 10L, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(5L, null);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
    }

    @Test
    void overConcurrentSessionLimit_throws() {
        tenantQuota(new TenantQuotaConfig("t1", null, 2L, null, null));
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
        tenantQuota(new TenantQuotaConfig("t1", null, 2L, null, null));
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
        // 四字段全空的覆盖记录等价于不限额：不计数、不读 Redis。
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        TenantQuotaMiddleware m = middleware(999L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(redis, never()).execute(any(), anyList());
    }

    @Test
    void nullTenant_failOpen() {
        tenantQuota(new TenantQuotaConfig("t1", 1L, 1L, null, null));
        TenantQuotaMiddleware m = middleware(999L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(redis, never()).execute(any(), anyList());
    }

    @Test
    void redisUnavailable_failOpen() {
        tenantQuota(new TenantQuotaConfig("t1", 1L, 1L, null, null));
        TenantContext.set("t1", io.yunxi.definition.TenantStatus.ACTIVE);
        when(redisProvider.getIfAvailable()).thenReturn(null);
        TenantQuotaMiddleware m = new TenantQuotaMiddleware(configCenter, redisProvider);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
    }

    @Test
    void overTenantDailyTokenLimit_throws() {
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, 1000L));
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
        tenantQuota(new TenantQuotaConfig("t1", null, null, null, 1000L));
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
                .thenReturn(Optional.of(new UserQuotaConfig("t1", "u1", 300L)));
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
                .thenReturn(Optional.of(new UserQuotaConfig("t1", "u1", 1000L)));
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
                .thenReturn(Optional.of(new UserQuotaConfig("t1", "u1", 1L)));
        // 未绑定用户身份（InvocationContext 为 null）→ 用户维度不可归因，fail-open。
        TenantQuotaMiddleware m = middleware(0L, 999L);
        assertThat(run(m, Flux.just(mock(AgentEvent.class)))).hasSize(1);
        verify(configCenter, never()).getUserQuotaConfig(any(), any());
    }
}
