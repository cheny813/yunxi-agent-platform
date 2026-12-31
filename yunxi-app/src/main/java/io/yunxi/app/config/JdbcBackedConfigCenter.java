package io.yunxi.app.config;

import io.yunxi.config.ApplicationOnboardingStore;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.config.ConfigRevisionGate;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.AgentRule;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.ApplicationClaimToken;
import io.yunxi.definition.ApplicationRegistrationRequest;
import io.yunxi.definition.ApplicationRegistrationStatus;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.CustomAgentVersion;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ModelBinding;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.definition.OrgQuotaConfig;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantQuotaConfig;
import io.yunxi.definition.UserQuotaConfig;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEvent;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.runtime.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 应用平面。基于 PostgreSQL 的 {@link ConfigCenter} 实现：三类配置（Agent 定义 / 租户→Agent 分配 /
 * 租户定义与状态）与配置片段的<strong>唯一真相源</strong>落平台自有 PostgreSQL 库，进程内镜像为读穿透缓存。
 *
 * <p>设计要点：
 * <ul>
 *   <li>单表 {@code <prefix>config}（kol/…）：{@code (kind, item_id)} 主键 + JSON payload，
 *       PostgreSQL {@code INSERT ... ON CONFLICT DO UPDATE} 原子 upsert，多实例并发写由唯一键仲裁，不新造锁；</li>
 *   <li>启动期 {@link #loadImage()} 一次性全量加载三类到内存镜像，{@code admit()/getAgentSpec()} 等
 *       热路径只读内存、不查库；</li>
 *   <li>写入落库后更新本实例镜像，并经 {@link CrossInstanceEventBus} 广播失效——其它实例收到事件后
 *       从共享库重读对应类别镜像（最终一致，事件为信号不携带数据）；总线不可达时 fail-open，仅 WARN；</li>
 *   <li>{@link #isSharedAcrossInstances()} 恒为 true：PostgreSQL 写入跨实例可见，供一致性护栏判定。</li>
 * </ul>
 *
 * <p>生产配置的唯一 ConfigCenter 实现（全局唯一 Bean）；进程内实现仅用于测试代码，不在生产装配路径。
 */
public class JdbcBackedConfigCenter implements ConfigCenter, ApplicationOnboardingStore, AutoCloseable {

    /** 配置中心加载/广播日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(JdbcBackedConfigCenter.class);

    /** PostgreSQL 单表中 Agent 定义行的 kind 值。 */
    private static final String KIND_AGENT_SPEC = "agent_spec";
    /** 租户→Agent 分配行的 kind 值（全局单行）。 */
    private static final String KIND_ALLOCATION = "tenant_allocation";
    /** 租户定义行的 kind 值。 */
    private static final String KIND_TENANT = "tenant";
    /** 已注册应用行的 kind 值。 */
    private static final String KIND_APPLICATION = "registered_application";
    /** 应用凭证行的 kind 值。 */
    private static final String KIND_APPLICATION_CREDENTIAL = "application_credential";
    /** 平台管理员口令凭证行的 kind 值（BCrypt 哈希；认证路径恒走后端直读，不进镜像）。 */
    private static final String KIND_ADMIN_CREDENTIAL = "admin_credential";
    /** 渠道身份绑定行的 kind 值。 */
    private static final String KIND_IDENTITY_LINK = "identity_link";
    /** 调用者策略行的 kind 值。 */
    private static final String KIND_CALLER_POLICY = "caller_policy";

    /** kind：租户配额覆盖（管理端写入，运行时 TenantQuotaMiddleware 读）。 */
    private static final String KIND_TENANT_QUOTA = "tenant_quota";
    /** kind：用户级配额覆盖（管理端写入，运行时 TenantQuotaMiddleware 读）。 */
    private static final String KIND_USER_QUOTA = "user_quota";
    /** kind：机构聚合配额覆盖（管理端写入，运行时 TenantQuotaMiddleware 读）。 */
    private static final String KIND_ORG_QUOTA = "org_quota";
    /** kind：AI 场景归因策略覆盖（管理端写入，归因解析器读）。 */
    private static final String KIND_AI_SCENE_POLICY = "ai_scene_policy";
    /** kind：AI 场景预算配置（管理端写入，受治理模型调用入口读）。 */
    private static final String KIND_AI_BUDGET = "ai_budget";
    /** kind：模型目录条目（管理端写入，运行时经框架 ModelRegistry 翻译注册）。 */
    private static final String KIND_MODEL_CATALOG = "model_catalog";
    /** kind：租户级模型绑定（管理端写入，逐调用路由读）。 */
    private static final String KIND_MODEL_BINDING = "model_binding";
    /** kind：Agent 长期权限规则集（HITL 裁决沉淀，构建期合并进权限上下文）。 */
    private static final String KIND_PERMISSION_RULE = "permission_rule";
    /** 配置片段行的 kind 值。 */
    private static final String KIND_FRAGMENT = "fragment";
    /** 租户级工作区规则行的 kind 值。 */
    private static final String KIND_AGENT_RULE = "agent_rule";
    /** 自定义 Agent head 行的 kind 值。 */
    private static final String KIND_CUSTOM_AGENT = "custom_agent";
    /** 自定义 Agent 版本历史行的 kind 值（只追加）。 */
    private static final String KIND_CUSTOM_AGENT_VERSION = "custom_agent_version";
    /** 第三方应用自助接入申请单的 kind 值。 */
    private static final String KIND_ONBOARDING_REQUEST = "application_onboarding_request";
    /** 一次性领取令牌的 kind 值（仅存 hash）。 */
    private static final String KIND_ONBOARDING_CLAIM = "application_claim_token";
    /** 全局单行分配记录固定使用的 itemId。 */
    private static final String ALLOCATION_ID = "__global__";

    /** 平台数据源（PostgreSQL 连接由 Spring 管理）。 */
    private final DataSource dataSource;
    /** 跨实例失效事件总线；null（standalone/测试）时跳过广播。 */
    private final CrossInstanceEventBus eventBus;
    /** 通用 kind-revision 栅栏：读前比对、写后递增；无 Redis 的 standalone 装配为 no-op。 */
    private final ConfigRevisionGate revisionGate;
    /** 本实例已加载的 Agent 族版本号（发布包 spec）。 */
    private volatile long agentRevision = 0L;
    /** 本实例已加载的租户配置族版本号（租户 / 应用 / 凭证 / 身份 / 策略 / 分配）。 */
    private volatile long tenantRevision = 0L;
    /** 完整表名（tablePrefix + config）。 */
    private final String table;
    /** MyBatis 会话工厂。 */
    private final SqlSessionFactory sqlSessionFactory;

    /** AgentSpec 内存镜像：key=agentId。 */
    private volatile Map<String, AgentSpec> agentSpecs = Map.of();
    /**
     * 租户配置族的单一不可变快照：租户 / 应用 / 凭证 / 身份 / 策略 / 全局分配。
     * 整体替换（一次 volatile 写）保证读线程不会看到"新租户 + 旧凭证"的撕裂状态。
     */
    private volatile TenantImage tenantImage = TenantImage.empty();
    /** 租户快照读-改-写专用锁：保证跨类别并发写不互相覆盖（写写串行，读路径无锁）。 */
    private final Object tenantImageLock = new Object();
    /**
     * DB 变更日志游标：读路径据此自证新鲜，不依赖 Redis 版本信号或瞬时广播。
     * 构造期 loadImage 已全量加载，游标初始化为当时日志 max seq，避免启动即全量重载。
     */
    private volatile long lastSeenSeq = -1L;
    /** 日志追平节流：同一请求内多个读点共享一次检查窗口，避免每读点 1 次 DB RTT。 */
    private final java.util.concurrent.atomic.AtomicLong lastLogCheckNanos =
            new java.util.concurrent.atomic.AtomicLong(0L);
    /** 日志追平节流窗口（纳秒）：100ms 内最多查一次 DB 变更日志。 */
    private static final long LOG_CHECK_INTERVAL_NANOS = 100_000_000L;
    /** Agent 长期权限规则集镜像：key=agentId。 */
    private volatile Map<String, AgentPermissionRuleset> permissionRulesets = Map.of();
    /** 租户配额覆盖镜像：key=tenantId。 */
    private volatile Map<String, TenantQuotaConfig> tenantQuotaConfigs = Map.of();
    /** 用户级配额覆盖镜像：key=tenantId:userId。 */
    private volatile Map<String, UserQuotaConfig> userQuotaConfigs = Map.of();
    /** 机构聚合配额覆盖镜像：key=tenantId:orgId。 */
    private volatile Map<String, OrgQuotaConfig> orgQuotaConfigs = Map.of();
    /** AI 场景归因策略镜像：key=sceneCode。 */
    private volatile Map<String, io.yunxi.definition.AiScenePolicy> aiScenePolicies = Map.of();
    /** AI 场景预算配置镜像：key=budgetKey。 */
    private volatile Map<String, io.yunxi.definition.AiBudgetConfig> aiBudgetConfigs = Map.of();
    /** 模型目录镜像：key=逻辑名。 */
    private volatile Map<String, ModelCatalogEntry> modelCatalog = Map.of();
    /** 租户模型绑定镜像：key=tenantId。 */
    private volatile Map<String, ModelBinding> modelBindings = Map.of();
    /** 配置片段镜像：key=fragmentId。 */
    private volatile Map<String, ConfigFragment> fragments = Map.of();
    /** 租户工作区规则镜像：key=tenantId:name。 */
    private volatile Map<String, AgentRule> agentRules = Map.of();
    /** 自定义 Agent head 镜像：key=agentId。 */
    private volatile Map<String, CustomAgentDefinition> customAgents = Map.of();
    /** 自定义 Agent 版本镜像：key=agentId:vN。 */
    private volatile Map<String, CustomAgentVersion> customAgentVersions = Map.of();
    /** 失效事件订阅句柄列表，供 close 时释放。 */
    private volatile List<reactor.core.Disposable> invalidationHandles = List.of();

    /**
     * 租户配置族不可变快照。一次 volatile 赋值整体替换，消除逐字段赋值造成的安全状态撕裂。
     *
     * @param tenants       租户镜像，key=tenantId
     * @param applications  已注册应用镜像，key=appId
     * @param credentials   应用凭证镜像，key=appId:keyId
     * @param identityLinks 身份绑定镜像，key=tenantId:channel:externalUserKey
     * @param callerPolicies 调用者策略镜像，key=tenantId:scope
     * @param allocation    全局租户→Agent 分配（单行）
     */
    private record TenantImage(
            Map<String, Tenant> tenants,
            Map<String, RegisteredApplication> applications,
            Map<String, ApplicationCredential> credentials,
            Map<String, IdentityLink> identityLinks,
            Map<String, CallerPolicy> callerPolicies,
            TenantAgentAllocation allocation) {

        /** 全空的初始快照，供构造期尚未加载时占位。 */
        static TenantImage empty() {
            return new TenantImage(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                    new TenantAgentAllocation(Map.of(), java.util.Set.of()));
        }
    }

    /** 表名前缀白名单：MyBatis 的 ${table} 是文本替换，必须拒绝任何非标识符字符。 */
    private static final java.util.regex.Pattern SAFE_TABLE_PREFIX =
            java.util.regex.Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    /** 兼容无版本栅栏的装配（standalone / 既有测试）：栅栏退化为 no-op，行为与无 Redis 时一致。 */
    public JdbcBackedConfigCenter(DataSource dataSource, CrossInstanceEventBus eventBus, String tablePrefix) {
        this(dataSource, eventBus, tablePrefix, null);
    }

    /** 注入数据源、可选事件总线、表名前缀与版本栅栏构造配置中心；构造期全量加载镜像，DB 不可达即 fail-fast。 */
    public JdbcBackedConfigCenter(DataSource dataSource, CrossInstanceEventBus eventBus, String tablePrefix,
            ConfigRevisionGate revisionGate) {
        this.dataSource = java.util.Objects.requireNonNull(dataSource, "dataSource");
        this.eventBus = eventBus; // 可为 null（standalone / 测试），失效广播跳过
        this.revisionGate = revisionGate != null ? revisionGate : ConfigRevisionGate.noOp();
        String prefix = tablePrefix == null || tablePrefix.isEmpty() ? "yunxi_" : tablePrefix;
        if (!SAFE_TABLE_PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("非法 ConfigCenter 表名前缀（只允许字母/数字/下划线，且首字符非数字）: "
                    + prefix);
        }
        this.table = prefix + "config";
        Environment environment = new Environment(
                "yunxi-config-center", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(ConfigCenterMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
        // 启动即就绪：全量加载镜像。表由部署期 SQL 脚本（config-center-schema.sql）预建；
        // 数据库不可达或表缺失时 fail-fast，不放行一个空镜像实例。
        loadImage();
    }

    /** 启动期全量加载镜像（读穿透缓存的冷启动填充）。 */
    public void loadImage() {
        agentSpecs = loadAll(KIND_AGENT_SPEC, AgentSpec.class, s -> s.identity().agentId());
        permissionRulesets = loadAll(KIND_PERMISSION_RULE,
                AgentPermissionRuleset.class,
                AgentPermissionRuleset::itemId);
        tenantQuotaConfigs = loadAll(KIND_TENANT_QUOTA, TenantQuotaConfig.class,
                TenantQuotaConfig::itemId);
        userQuotaConfigs = loadAll(KIND_USER_QUOTA, UserQuotaConfig.class,
                UserQuotaConfig::itemId);
        orgQuotaConfigs = loadAll(KIND_ORG_QUOTA, OrgQuotaConfig.class,
                OrgQuotaConfig::itemId);
        aiScenePolicies = loadAll(KIND_AI_SCENE_POLICY, io.yunxi.definition.AiScenePolicy.class,
                io.yunxi.definition.AiScenePolicy::itemId);
        aiBudgetConfigs = loadAll(KIND_AI_BUDGET, io.yunxi.definition.AiBudgetConfig.class,
                io.yunxi.definition.AiBudgetConfig::itemId);
        modelCatalog = loadAll(KIND_MODEL_CATALOG, ModelCatalogEntry.class,
                ModelCatalogEntry::itemId);
        modelBindings = loadAll(KIND_MODEL_BINDING, ModelBinding.class,
                ModelBinding::itemId);
        fragments = loadAll(KIND_FRAGMENT, ConfigFragment.class, ConfigFragment::id);
        agentRules = loadAll(KIND_AGENT_RULE, AgentRule.class, AgentRule::itemId);
        customAgents = loadAll(KIND_CUSTOM_AGENT, CustomAgentDefinition.class,
                CustomAgentDefinition::agentId);
        customAgentVersions = loadAll(KIND_CUSTOM_AGENT_VERSION, CustomAgentVersion.class,
                CustomAgentVersion::itemId);
        tenantImage = loadTenantImage();
        log.info("[ConfigCenter] 已从 PostgreSQL 加载配置镜像：AgentSpec={} 租户={} 片段={} 身份绑定={}",
                agentSpecs.size(), tenantImage.tenants().size(), fragments.size(),
                tenantImage.identityLinks().size());
        // 冷启动已全量加载，游标从当前日志末尾开始，避免启动即重复回放历史信号。
        // 日志表尚未部署（如旧库）时降级为 0，写路径仍会 fail-fast 暴露缺失表。
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            lastSeenSeq = session.getMapper(ConfigCenterMapper.class).currentSeq(table);
        } catch (RuntimeException e) {
            log.warn("[ConfigCenter] 变更日志表不可读，游标降级为 0: {}", e.getMessage());
            lastSeenSeq = 0L;
        }
    }

    /** 从 PostgreSQL 载入完整租户配置族，构建单一不可变快照。 */
    private TenantImage loadTenantImage() {
        Map<String, Tenant> tenants = loadAll(KIND_TENANT, Tenant.class, Tenant::tenantId);
        Map<String, RegisteredApplication> applications =
                loadAll(KIND_APPLICATION, RegisteredApplication.class, RegisteredApplication::appId);
        Map<String, ApplicationCredential> credentials = loadAll(KIND_APPLICATION_CREDENTIAL,
                ApplicationCredential.class, ApplicationCredential::itemId);
        Map<String, IdentityLink> identityLinks = loadAll(KIND_IDENTITY_LINK, IdentityLink.class,
                IdentityLink::itemId);
        Map<String, CallerPolicy> callerPolicies = loadAll(KIND_CALLER_POLICY, CallerPolicy.class,
                CallerPolicy::itemId);
        TenantAgentAllocation allocation = TenantImage.empty().allocation();
        String allocationJson = readOne(KIND_ALLOCATION, ALLOCATION_ID);
        if (allocationJson != null) {
            allocation = parse(allocationJson, TenantAgentAllocation.class);
        }
        return new TenantImage(tenants, applications, credentials, identityLinks, callerPolicies, allocation);
    }

    /** 全量读取并构建不可变快照，整体替换镜像——避免"只 put 不 remove"导致删除跨实例残留。 */
    private <T, K> Map<K, T> loadAll(String kind, Class<T> type,
            java.util.function.Function<T, K> keyExtractor) {
        Map<K, T> snapshot = new java.util.HashMap<>();
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            for (String json : session.getMapper(ConfigCenterMapper.class).loadAll(table, kind)) {
                T value = parse(json, type);
                snapshot.put(keyExtractor.apply(value), value);
            }
        } catch (RuntimeException e) {
            throw new IllegalStateException("加载 ConfigCenter 镜像失败 kind=" + kind + ": " + e.getMessage(), e);
        }
        return Map.copyOf(snapshot);
    }

    /** 不可变快照的增删：写时复制，读路径无锁。 */
    private static <K, V> Map<K, V> plus(Map<K, V> source, K key, V value) {
        Map<K, V> next = new java.util.HashMap<>(source);
        next.put(key, value);
        return Map.copyOf(next);
    }

    /** 不可变快照的删除：写时复制；key 不存在时原样返回。 */
    private static <K, V> Map<K, V> minus(Map<K, V> source, K key) {
        if (!source.containsKey(key)) {
            return source;
        }
        Map<K, V> next = new java.util.HashMap<>(source);
        next.remove(key);
        return Map.copyOf(next);
    }

    /** 按 kind + itemId 从 PostgreSQL 读取单条 payload JSON；不存在返回 null。 */
    private String readOne(String kind, String id) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(ConfigCenterMapper.class).readOne(table, kind, id);
        } catch (RuntimeException e) {
            throw new IllegalStateException("读取 ConfigCenter 行失败 kind=" + kind + " id=" + id + ": " + e.getMessage(), e);
        }
    }

    /**
     * 通用安全直读：绕过本实例 JVM 镜像，直读 PostgreSQL 真相源的单行。
     *
     * <p>专供安全闸门在 follower / 版本栅栏落后时使用——此时镜像可能仍显示 ACTIVE，
     * 而其它实例已提交 SUSPENDED/REVOKED；直接查库才能即时拒绝。DB 不可读时 fail-fast
     * （由调用方决定 fail-closed），绝不静默退回陈旧镜像。</p>
     */
    private <T> java.util.Optional<T> readDirect(String kind, String id, Class<T> type) {
        try {
            String json = readOne(kind, id);
            return json == null ? java.util.Optional.empty() : java.util.Optional.of(parse(json, type));
        } catch (RuntimeException e) {
            // 真相源不可读：返回 empty 由闸门按自身语义降级（认证门 fail-closed，租户门 fail-open），
            // 不向调用栈抛异常——安全闸门契约要求"不抛异常"。
            log.error("[ConfigCenter] 安全直读失败 kind={} id={}: {}", kind, id, e.getMessage());
            return java.util.Optional.empty();
        }
    }

    /** 安全直读租户：绕过镜像直查 PostgreSQL。 */
    @Override
    public java.util.Optional<Tenant> getTenantDirect(String tenantId) {
        return readDirect(KIND_TENANT, tenantId, Tenant.class);
    }

    /** 安全直读应用：绕过镜像直查 PostgreSQL。 */
    @Override
    public java.util.Optional<RegisteredApplication> getApplicationDirect(String appId) {
        return readDirect(KIND_APPLICATION, appId, RegisteredApplication.class);
    }

    /** 安全直读凭证：绕过镜像直查 PostgreSQL（键为 appId:keyId）。 */
    @Override
    public java.util.Optional<ApplicationCredential> getCredentialDirect(String appId, String keyId) {
        return readDirect(KIND_APPLICATION_CREDENTIAL, appId + ":" + keyId, ApplicationCredential.class);
    }

    /**
     * 原子 upsert 单条 payload 到 PostgreSQL，并在同一事务内追加变更信号。
     *
     * <p>数据行与变更日志同生共死：任一步失败则整体回滚，
     * 绝不留下"数据已变、信号永缺"导致其它实例永久陈旧的孤行。</p>
     */
    private void upsert(String kind, String id, Object payload) {
        String json = write(payload);
        String ts = java.time.Instant.now().toString();
        writeWithSignal(kind, id, "UPSERT", mapper -> mapper.upsert(table, kind, id, json, ts),
                "写入 ConfigCenter 失败 kind=" + kind + " id=" + id);
    }

    /** 按 kind + itemId 删除单条 PostgreSQL 行，并在同一事务内追加变更信号。 */
    private void delete(String kind, String id) {
        writeWithSignal(kind, id, "DELETE", mapper -> mapper.delete(table, kind, id),
                "删除 ConfigCenter 行失败 kind=" + kind + " id=" + id);
    }

    /** 数据写 + 信号写在同一个显式本地事务；失败 rollback 并 fail-fast。 */
    private void writeWithSignal(String kind, String id, String op,
            java.util.function.ToIntFunction<ConfigCenterMapper> dataWrite, String failureMessage) {
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            ConfigCenterMapper mapper = session.getMapper(ConfigCenterMapper.class);
            dataWrite.applyAsInt(mapper);
            mapper.appendChange(table, kind, id, op, java.time.Instant.now().toString());
            session.commit();
        } catch (RuntimeException e) {
            throw new IllegalStateException(failureMessage + ": " + e.getMessage(), e);
        }
    }

    /** 事件总线非空时发布失效事件（信号不携带数据）；null 时跳过（standalone/测试）。 */
    private void broadcast(CrossInstanceEventType type) {
        broadcast(type, Map.of());
    }

    /** 带载荷的定点事件（如 AGENT_REMOVED 携带 agentId），供订阅方做精确处理。 */
    private void broadcast(CrossInstanceEventType type, Map<String, Object> payload) {
        if (eventBus == null) {
            return;
        }
        eventBus.publish(CrossInstanceEvent.of(type, payload, null));
    }

    /**
     * 读入口：Agent 族版本落后时从共享库整体重载 Agent 定义 / 在线定义 / 片段镜像。
     * 先读到权威版本再重载，且本地版本只推进到该值——重载期间若又被写入，下次读会再次检测到落后。
     */
    private void ensureAgentFresh() {
        String kind = ConfigRevisionGate.GROUP_AGENT;
        // Redis 可用且版本未落后时走快路径（0 DB RTT）；无 Redis 或版本落后时查真相日志。
        // DB 日志是真相源：无条件先按节流窗口追平，不受 Redis bump 是否成功影响。
        catchUpFromLogIfDue();
        if (revisionGate.isEnabled() && revisionGate.ensureFresh(kind, agentRevision)) {
            return;
        }
        long observed = revisionGate.version(kind);
        if (observed > agentRevision) {
            reloadAgentAndFragmentImage();
            agentRevision = Math.max(agentRevision, observed);
        }
    }

    /** 读入口：租户配置族版本落后时整体重载租户 / 应用 / 凭证 / 身份 / 策略 / 分配镜像。 */
    private void ensureTenantFresh() {
        String kind = ConfigRevisionGate.GROUP_TENANT;
        // DB 日志是真相源：无条件先按节流窗口追平，不受 Redis bump 是否成功影响。
        catchUpFromLogIfDue();
        if (revisionGate.isEnabled() && revisionGate.ensureFresh(kind, tenantRevision)) {
            return;
        }
        long observed = revisionGate.version(kind);
        if (observed > tenantRevision) {
            reloadTenantImage();
            tenantRevision = Math.max(tenantRevision, observed);
        }
    }

    /**
     * 节流版日志追平：100ms 窗口内最多查一次 DB，单请求多读点共享一次开销。
     * 窗口基于单调时钟，不受系统时间调整影响。
     */
    private void catchUpFromLogIfDue() {
        long now = System.nanoTime();
        long last = lastLogCheckNanos.get();
        if (last != 0L && now - last < LOG_CHECK_INTERVAL_NANOS) {
            return;
        }
        if (lastLogCheckNanos.compareAndSet(last, now)) {
            catchUpFromLog();
        }
    }

    /**
     * 读路径自证新鲜：从 DB 变更日志追平本实例镜像，不依赖 Redis 版本信号或瞬时广播。
     *
     * <p>游标只在重载成功后前移；重载失败保留旧游标，下次读重试（幂等整体重载）。
     * 一批最多 100 条，覆盖多实例并发写的增量；超过上限时下次读继续追。</p>
     */
    private void catchUpFromLog() {
        java.util.List<java.util.Map<String, Object>> changes;
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            changes = session.getMapper(ConfigCenterMapper.class).readChanges(table, lastSeenSeq, 100);
        } catch (RuntimeException e) {
            // DB 不可读：不阻断读路径（安全闸门另有直读兜底）；保留游标，下次重试。
            log.warn("[ConfigCenter] 变更日志追平失败，保留游标 seq={}: {}", lastSeenSeq, e.getMessage());
            return;
        }
        if (changes.isEmpty()) {
            return;
        }
        boolean tenantChanged = false;
        boolean agentChanged = false;
        long maxSeq = lastSeenSeq;
        for (java.util.Map<String, Object> row : changes) {
            Object rawKind = row.get("KIND");
            if (rawKind == null) {
                rawKind = row.get("kind");
            }
            String kind = rawKind == null ? "" : String.valueOf(rawKind);
            if (isTenantKind(kind)) {
                tenantChanged = true;
            } else if (isAgentKind(kind)) {
                agentChanged = true;
            }
            Object seq = row.get("SEQ") != null ? row.get("SEQ") : row.get("seq");
            if (seq instanceof Number n) {
                maxSeq = Math.max(maxSeq, n.longValue());
            }
        }
        if (agentChanged) {
            reloadAgentAndFragmentImage();
        }
        if (tenantChanged) {
            reloadTenantImage();
        }
        // 游标只在重载成功后前移。
        lastSeenSeq = maxSeq;
    }

    /** 租户族 kind 判定（与 reloadTenantImage 重载的配置类别保持一致）。 */
    private static boolean isTenantKind(String kind) {
        return KIND_TENANT.equals(kind) || KIND_APPLICATION.equals(kind)
                || KIND_APPLICATION_CREDENTIAL.equals(kind) || KIND_IDENTITY_LINK.equals(kind)
                || KIND_CALLER_POLICY.equals(kind) || KIND_ALLOCATION.equals(kind)
                || KIND_TENANT_QUOTA.equals(kind) || KIND_USER_QUOTA.equals(kind)
                || KIND_ORG_QUOTA.equals(kind)
                || KIND_AI_SCENE_POLICY.equals(kind) || KIND_AI_BUDGET.equals(kind)
                || KIND_MODEL_CATALOG.equals(kind) || KIND_MODEL_BINDING.equals(kind)
                || KIND_AGENT_RULE.equals(kind);
    }

    /** Agent 族 kind 判定（与 reloadAgentAndFragmentImage 覆盖的类别一致）。 */
    private static boolean isAgentKind(String kind) {
        return KIND_AGENT_SPEC.equals(kind) || KIND_FRAGMENT.equals(kind)
                || KIND_CUSTOM_AGENT.equals(kind)
                || KIND_CUSTOM_AGENT_VERSION.equals(kind);
    }

    /** 写入口：数据已落库且本实例镜像已更新后，递增对应 kind 的版本号。 */
    private void bumpRevision(String kind) {
        revisionGate.bump(kind);
    }

    /** 序列化载荷为 JSON；失败抛 IllegalStateException。 */
    private static String write(Object value) {
        try {
            return Json.objectMapper().writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化 ConfigCenter 载荷失败: " + e.getMessage(), e);
        }
    }

    /** 反序列化 JSON 为指定类型；失败抛 IllegalStateException。 */
    private static <T> T parse(String json, Class<T> type) {
        try {
            return Json.objectMapper().readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException("反序列化 ConfigCenter 载荷失败 type=" + type + ": " + e.getMessage(), e);
        }
    }

    /** 恒为 true：PostgreSQL 写入跨实例可见，供一致性护栏判定。 */
    @Override
    public boolean isSharedAcrossInstances() {
        return true;
    }

    /** 注册（覆盖）配置片段：落库 + 更新镜像 + 广播 + 递增 Agent 族版本。 */
    @Override
    public void registerFragment(ConfigFragment fragment) {
        upsert(KIND_FRAGMENT, fragment.id(), fragment);
        fragments = plus(fragments, fragment.id(), fragment);
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 按 ID 读取配置片段；不存在抛 IllegalArgumentException。 */
    @Override
    public ConfigFragment getFragment(String id) {
        ensureAgentFresh();
        ConfigFragment fragment = fragments.get(id);
        if (fragment == null) {
            throw new IllegalArgumentException("unknown fragment: " + id);
        }
        return fragment;
    }

    /** 注册（覆盖）Agent 定义：落库 + 更新镜像 + 广播 + 递增 Agent 族版本。 */
    @Override
    public void registerAgentSpec(AgentSpec spec) {
        String id = spec.identity().agentId();
        upsert(KIND_AGENT_SPEC, id, spec);
        agentSpecs = plus(agentSpecs, id, spec);
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 读穿透：从内存镜像取 AgentSpec；不存在抛异常（不静默跳过）。 */
    @Override
    public AgentSpec getAgentSpec(String agentId) {
        ensureAgentFresh();
        AgentSpec spec = agentSpecs.get(agentId);
        if (spec == null) {
            throw new IllegalArgumentException("unknown agent spec: " + agentId);
        }
        return spec;
    }

    /** 返回全部 AgentSpec 定义（不可变快照）。 */
    @Override
    public Collection<AgentSpec> listAgentSpecs() {
        ensureAgentFresh();
        return List.copyOf(agentSpecs.values());
    }

    /** 移除 Agent 定义：删库 + 更新镜像 + 广播 + 递增 Agent 族版本。 */
    @Override
    public void removeAgentSpec(String agentId) {
        delete(KIND_AGENT_SPEC, agentId);
        agentSpecs = minus(agentSpecs, agentId);
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        broadcast(CrossInstanceEventType.AGENT_REMOVED, Map.of("agentId", agentId));
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 判断内存镜像中是否存在指定 agentId 的定义。 */
    @Override
    public boolean containsAgentSpec(String agentId) {
        ensureAgentFresh();
        return agentSpecs.containsKey(agentId);
    }

    /** 覆盖全局租户→Agent 分配：落库 + 整体替换快照 + 广播 + 递增租户配置族版本。 */
    @Override
    public void registerTenantAllocation(TenantAgentAllocation value) {
        upsert(KIND_ALLOCATION, ALLOCATION_ID, value);
        synchronized (tenantImageLock) {
            TenantImage current = this.tenantImage;
            this.tenantImage = new TenantImage(current.tenants(), current.applications(), current.credentials(),
                    current.identityLinks(), current.callerPolicies(), value);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 返回当前全局租户→Agent 分配镜像。 */
    @Override
    public TenantAgentAllocation getTenantAllocation() {
        ensureTenantFresh();
        return tenantImage.allocation();
    }

    /** 注册（覆盖）租户：落库 + 整体替换快照 + 广播 + 递增租户配置族版本。 */
    @Override
    public void registerTenant(Tenant tenant) {
        upsert(KIND_TENANT, tenant.tenantId(), tenant);
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(plus(c.tenants(), tenant.tenantId(), tenant), c.applications(),
                    c.credentials(), c.identityLinks(), c.callerPolicies(), c.allocation());
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按 tenantId 从快照取租户；不存在返回 empty。 */
    @Override
    public Optional<Tenant> getTenant(String tenantId) {
        ensureTenantFresh();
        return Optional.ofNullable(tenantImage.tenants().get(tenantId));
    }

    /** 返回全部租户（不可变快照）。 */
    @Override
    public List<Tenant> listTenants() {
        ensureTenantFresh();
        return List.copyOf(tenantImage.tenants().values());
    }

    /** 注册（覆盖）应用：落库 + 整体替换快照 + 广播 + 递增租户配置族版本。 */
    @Override
    public void registerApplication(RegisteredApplication application) {
        upsert(KIND_APPLICATION, application.appId(), application);
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(c.tenants(), plus(c.applications(), application.appId(), application),
                    c.credentials(), c.identityLinks(), c.callerPolicies(), c.allocation());
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（或覆盖）平台管理员口令凭证：落库到独立 kind 行（按用户名 upsert，最新胜出）。 */
    @Override
    public void registerAdminCredential(AdminCredential credential) {
        upsert(KIND_ADMIN_CREDENTIAL, credential.username(), credential);
    }

    /**
     * 管理员凭证不做镜像：口令变更须跨实例即时生效，认证路径恒走后端直读（管理面认证为低频路径，
     * 单次 DB RTT 可接受，换取「改密即全局生效」的确定性）。本方法与直读同语义。
     */
    @Override
    public Optional<AdminCredential> getAdminCredential(String username) {
        return getAdminCredentialDirect(username);
    }

    /** 从后端权威存储直读管理员凭证；行不存在返回 empty。 */
    @Override
    public Optional<AdminCredential> getAdminCredentialDirect(String username) {
        return readDirect(KIND_ADMIN_CREDENTIAL, username, AdminCredential.class);
    }

    /** 原子条件插入管理员凭证：已存在返回 false 不覆盖（不进镜像，认证路径恒直读）。 */
    @Override
    public boolean registerAdminCredentialIfAbsent(AdminCredential credential) {
        String json = write(credential);
        String ts = java.time.Instant.now().toString();
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            ConfigCenterMapper mapper = session.getMapper(ConfigCenterMapper.class);
            int inserted = mapper.insertIfAbsent(
                    table, KIND_ADMIN_CREDENTIAL, credential.username(), json, ts);
            if (inserted > 0) {
                mapper.appendChange(table, KIND_ADMIN_CREDENTIAL, credential.username(), "INSERT", ts);
            }
            session.commit();
            return inserted > 0;
        } catch (RuntimeException e) {
            throw new IllegalStateException("原子写入管理员凭证失败 username="
                    + credential.username() + ": " + e.getMessage(), e);
        }
    }

    /** 从后端权威存储直读全部管理员凭证（管理员凭证不做镜像，列表恒直读）。 */
    @Override
    public List<AdminCredential> listAdminCredentials() {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(ConfigCenterMapper.class).loadAll(table, KIND_ADMIN_CREDENTIAL)
                    .stream()
                    .map(json -> parse(json, AdminCredential.class))
                    .toList();
        } catch (RuntimeException e) {
            throw new IllegalStateException("列出管理员凭证失败: " + e.getMessage(), e);
        }
    }

    /** 移除管理员凭证：删库（认证路径直读，删除即时全局生效）。 */
    @Override
    public void removeAdminCredential(String username) {
        delete(KIND_ADMIN_CREDENTIAL, username);
    }

    /** 按 appId 从快照取应用；不存在返回 empty。 */
    @Override
    public Optional<RegisteredApplication> getApplication(String appId) {
        ensureTenantFresh();
        return Optional.ofNullable(tenantImage.applications().get(appId));
    }

    /** 返回全部已注册应用（不可变快照）。 */
    @Override
    public List<RegisteredApplication> listApplications() {
        ensureTenantFresh();
        return List.copyOf(tenantImage.applications().values());
    }

    /** 注册（覆盖）应用凭证：落库 + 整体替换快照 + 广播 + 递增租户配置族版本。 */
    @Override
    public void registerCredential(ApplicationCredential credential) {
        upsert(KIND_APPLICATION_CREDENTIAL, credential.itemId(), credential);
        addCredentialToSnapshot(credential);
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 原子条件插入凭证：已存在返回 false 不覆盖（并发 create 的 409 判定依据）。 */
    @Override
    public boolean registerCredentialIfAbsent(ApplicationCredential credential) {
        String json = write(credential);
        String ts = java.time.Instant.now().toString();
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            ConfigCenterMapper mapper = session.getMapper(ConfigCenterMapper.class);
            int inserted = mapper.insertIfAbsent(
                    table, KIND_APPLICATION_CREDENTIAL, credential.itemId(), json, ts);
            if (inserted > 0) {
                mapper.appendChange(table, KIND_APPLICATION_CREDENTIAL, credential.itemId(), "UPSERT", ts);
            }
            session.commit();
            if (inserted > 0) {
                addCredentialToSnapshot(credential);
                broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
                bumpRevision(ConfigRevisionGate.GROUP_TENANT);
            }
            return inserted > 0;
        } catch (RuntimeException e) {
            throw new IllegalStateException("原子写入凭证失败 id=" + credential.itemId() + ": " + e.getMessage(), e);
        }
    }

    /** 把新增凭证合入当前快照并整体替换（单次 volatile 写）。 */
    private void addCredentialToSnapshot(ApplicationCredential credential) {
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(c.tenants(), c.applications(),
                    plus(c.credentials(), credential.itemId(), credential),
                    c.identityLinks(), c.callerPolicies(), c.allocation());
        }
    }

    /** 按 appId + keyId 从快照取凭证；不存在返回 empty。 */
    @Override
    public Optional<ApplicationCredential> getCredential(String appId, String keyId) {
        ensureTenantFresh();
        return Optional.ofNullable(tenantImage.credentials().get(appId + ":" + keyId));
    }

    /** 列出某应用名下全部凭证（前缀匹配 appId:），不含明文。 */
    @Override
    public List<ApplicationCredential> listCredentials(String appId) {
        ensureTenantFresh();
        String prefix = appId + ":";
        return tenantImage.credentials().entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix))
                .map(java.util.Map.Entry::getValue)
                .collect(java.util.stream.Collectors.toUnmodifiableList());
    }

    /** 移除凭证：删库 + 整体替换快照 + 广播 + 递增租户配置族版本。 */
    @Override
    public void removeCredential(String appId, String keyId) {
        delete(KIND_APPLICATION_CREDENTIAL, appId + ":" + keyId);
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(c.tenants(), c.applications(),
                    minus(c.credentials(), appId + ":" + keyId),
                    c.identityLinks(), c.callerPolicies(), c.allocation());
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）渠道身份绑定：落库 + 整体替换快照 + 广播 + 递增租户配置族版本（最新胜出）。 */
    @Override
    public void registerIdentityLink(IdentityLink link) {
        upsert(KIND_IDENTITY_LINK, link.itemId(), link);
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(c.tenants(), c.applications(), c.credentials(),
                    plus(c.identityLinks(), link.itemId(), link), c.callerPolicies(), c.allocation());
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按租户 + 渠道 + 渠道原始用户键读取身份绑定（热路径只读内存快照）。 */
    @Override
    public Optional<IdentityLink> getIdentityLink(String tenantId, String channel,
            String externalUserKey) {
        ensureTenantFresh();
        return Optional.ofNullable(tenantImage.identityLinks().get(tenantId + ":" + channel + ":" + externalUserKey));
    }

    /** 返回全部已注册身份绑定（不可变快照）。 */
    @Override
    public List<IdentityLink> listIdentityLinks() {
        ensureTenantFresh();
        return List.copyOf(tenantImage.identityLinks().values());
    }

    /** 按租户 + 渠道 + 渠道原始用户键移除身份绑定：删库 + 整体替换快照 + 广播 + 递增租户配置族版本。 */
    @Override
    public void removeIdentityLink(String tenantId, String channel, String externalUserKey) {
        String itemId = tenantId + ":" + channel + ":" + externalUserKey;
        delete(KIND_IDENTITY_LINK, itemId);
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(c.tenants(), c.applications(), c.credentials(),
                    minus(c.identityLinks(), itemId), c.callerPolicies(), c.allocation());
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）调用者策略：落库 + 整体替换快照 + 广播 + 递增租户配置族版本（最新胜出）。 */
    @Override
    public void registerCallerPolicy(CallerPolicy policy) {
        upsert(KIND_CALLER_POLICY, policy.itemId(), policy);
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(c.tenants(), c.applications(), c.credentials(), c.identityLinks(),
                    plus(c.callerPolicies(), policy.itemId(), policy), c.allocation());
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按租户 + 调用者范围读取调用者策略（热路径只读内存快照）；未知返回 empty（无调用者门，透传）。 */
    @Override
    public Optional<CallerPolicy> getCallerPolicy(String tenantId, String scope) {
        ensureTenantFresh();
        return Optional.ofNullable(tenantImage.callerPolicies().get(tenantId + ":" + scope));
    }

    /** 返回全部已注册调用者策略（不可变快照）。 */
    @Override
    public List<CallerPolicy> listCallerPolicies() {
        ensureTenantFresh();
        return List.copyOf(tenantImage.callerPolicies().values());
    }

    /** 按租户 + 调用者范围移除调用者策略：删库 + 整体替换快照 + 广播 + 递增租户配置族版本。 */
    @Override
    public void removeCallerPolicy(String tenantId, String scope) {
        String itemId = tenantId + ":" + scope;
        delete(KIND_CALLER_POLICY, itemId);
        synchronized (tenantImageLock) {
            TenantImage c = this.tenantImage;
            this.tenantImage = new TenantImage(c.tenants(), c.applications(), c.credentials(), c.identityLinks(),
                    minus(c.callerPolicies(), itemId), c.allocation());
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）租户配额覆盖：落库 + 更新镜像 + 广播 + 递增租户配置族版本（最新胜出）。 */
    @Override
    public void registerTenantQuotaConfig(TenantQuotaConfig config) {
        upsert(KIND_TENANT_QUOTA, config.itemId(), config);
        synchronized (tenantImageLock) {
            tenantQuotaConfigs = plus(tenantQuotaConfigs, config.itemId(), config);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按租户读取配额覆盖（热路径只读内存镜像）；未设置返回 empty（该租户不限额，fail-open）。 */
    @Override
    public Optional<TenantQuotaConfig> getTenantQuotaConfig(String tenantId) {
        ensureTenantFresh();
        return Optional.ofNullable(tenantQuotaConfigs.get(tenantId));
    }

    /** 返回全部租户配额覆盖（不可变快照）。 */
    @Override
    public List<TenantQuotaConfig> listTenantQuotaConfigs() {
        ensureTenantFresh();
        return List.copyOf(tenantQuotaConfigs.values());
    }

    /** 按租户移除配额覆盖：删库 + 更新镜像 + 广播 + 递增租户配置族版本，该租户回到不限额。 */
    @Override
    public void removeTenantQuotaConfig(String tenantId) {
        delete(KIND_TENANT_QUOTA, tenantId);
        synchronized (tenantImageLock) {
            tenantQuotaConfigs = minus(tenantQuotaConfigs, tenantId);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）用户级配额覆盖：落库 + 更新镜像 + 广播 + 递增租户配置族版本（最新胜出）。 */
    @Override
    public void registerUserQuotaConfig(UserQuotaConfig config) {
        upsert(KIND_USER_QUOTA, config.itemId(), config);
        synchronized (tenantImageLock) {
            userQuotaConfigs = plus(userQuotaConfigs, config.itemId(), config);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按租户 + 用户读取配额覆盖（热路径只读内存镜像）；未设置返回 empty（该用户不限额，fail-open）。 */
    @Override
    public Optional<UserQuotaConfig> getUserQuotaConfig(String tenantId, String userId) {
        ensureTenantFresh();
        return Optional.ofNullable(userQuotaConfigs.get(tenantId + ":" + userId));
    }

    /** 列出指定租户下的全部用户级配额覆盖（不可变快照）。 */
    @Override
    public List<UserQuotaConfig> listUserQuotaConfigs(String tenantId) {
        ensureTenantFresh();
        return userQuotaConfigs.values().stream()
                .filter(config -> config.tenantId().equals(tenantId))
                .toList();
    }

    /** 按租户 + 用户移除用户级配额覆盖：删库 + 更新镜像 + 广播 + 递增租户配置族版本，该用户回到不限额。 */
    @Override
    public void removeUserQuotaConfig(String tenantId, String userId) {
        delete(KIND_USER_QUOTA, tenantId + ":" + userId);
        synchronized (tenantImageLock) {
            userQuotaConfigs = minus(userQuotaConfigs, tenantId + ":" + userId);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）机构聚合配额：落库 + 更新镜像 + 广播 + 递增租户配置族版本（最新胜出）。 */
    @Override
    public void registerOrgQuotaConfig(OrgQuotaConfig config) {
        upsert(KIND_ORG_QUOTA, config.itemId(), config);
        synchronized (tenantImageLock) {
            orgQuotaConfigs = plus(orgQuotaConfigs, config.itemId(), config);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按租户 + 机构读取聚合配额覆盖（热路径只读内存镜像）；未设置返回 empty（该机构不限额，fail-open）。 */
    @Override
    public Optional<OrgQuotaConfig> getOrgQuotaConfig(String tenantId, String orgId) {
        ensureTenantFresh();
        return Optional.ofNullable(orgQuotaConfigs.get(tenantId + ":" + orgId));
    }

    /** 列出指定租户下的全部机构配额覆盖（不可变快照）。 */
    @Override
    public List<OrgQuotaConfig> listOrgQuotaConfigs(String tenantId) {
        ensureTenantFresh();
        return orgQuotaConfigs.values().stream()
                .filter(config -> config.tenantId().equals(tenantId))
                .toList();
    }

    /** 按租户 + 机构移除配额覆盖：删库 + 更新镜像 + 广播 + 递增版本，该机构回到不限额。 */
    @Override
    public void removeOrgQuotaConfig(String tenantId, String orgId) {
        delete(KIND_ORG_QUOTA, tenantId + ":" + orgId);
        synchronized (tenantImageLock) {
            orgQuotaConfigs = minus(orgQuotaConfigs, tenantId + ":" + orgId);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    @Override
    public void registerAiScenePolicy(io.yunxi.definition.AiScenePolicy policy) {
        upsert(KIND_AI_SCENE_POLICY, policy.itemId(), policy);
        synchronized (tenantImageLock) {
            aiScenePolicies = plus(aiScenePolicies, policy.itemId(), policy);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    @Override
    public Optional<io.yunxi.definition.AiScenePolicy> getAiScenePolicy(String sceneCode) {
        ensureTenantFresh();
        return Optional.ofNullable(aiScenePolicies.get(sceneCode));
    }

    @Override
    public List<io.yunxi.definition.AiScenePolicy> listAiScenePolicies() {
        ensureTenantFresh();
        return List.copyOf(aiScenePolicies.values());
    }

    @Override
    public void removeAiScenePolicy(String sceneCode) {
        delete(KIND_AI_SCENE_POLICY, sceneCode);
        synchronized (tenantImageLock) {
            aiScenePolicies = minus(aiScenePolicies, sceneCode);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    @Override
    public void registerAiBudgetConfig(io.yunxi.definition.AiBudgetConfig config) {
        upsert(KIND_AI_BUDGET, config.itemId(), config);
        synchronized (tenantImageLock) {
            aiBudgetConfigs = plus(aiBudgetConfigs, config.itemId(), config);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    @Override
    public Optional<io.yunxi.definition.AiBudgetConfig> getAiBudgetConfig(String budgetKey) {
        ensureTenantFresh();
        return Optional.ofNullable(aiBudgetConfigs.get(budgetKey));
    }

    @Override
    public List<io.yunxi.definition.AiBudgetConfig> listAiBudgetConfigs() {
        ensureTenantFresh();
        return List.copyOf(aiBudgetConfigs.values());
    }

    @Override
    public void removeAiBudgetConfig(String budgetKey) {
        delete(KIND_AI_BUDGET, budgetKey);
        synchronized (tenantImageLock) {
            aiBudgetConfigs = minus(aiBudgetConfigs, budgetKey);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）模型目录条目：落库 + 更新镜像 + 广播 + 递增租户配置族版本（最新胜出）。 */
    @Override
    public void registerModelCatalogEntry(ModelCatalogEntry entry) {
        upsert(KIND_MODEL_CATALOG, entry.itemId(), entry);
        synchronized (tenantImageLock) {
            modelCatalog = plus(modelCatalog, entry.itemId(), entry);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按逻辑名读取模型目录条目（热路径只读内存镜像）；未注册返回 empty。 */
    @Override
    public Optional<ModelCatalogEntry> getModelCatalogEntry(String logicalName) {
        ensureTenantFresh();
        return Optional.ofNullable(modelCatalog.get(logicalName));
    }

    /** 返回全部模型目录条目（不可变快照）。 */
    @Override
    public List<ModelCatalogEntry> listModelCatalogEntries() {
        ensureTenantFresh();
        return List.copyOf(modelCatalog.values());
    }

    /** 按逻辑名移除模型目录条目：删库 + 更新镜像 + 广播 + 递增租户配置族版本。 */
    @Override
    public void removeModelCatalogEntry(String logicalName) {
        delete(KIND_MODEL_CATALOG, logicalName);
        synchronized (tenantImageLock) {
            modelCatalog = minus(modelCatalog, logicalName);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）租户级模型绑定：落库 + 更新镜像 + 广播 + 递增租户配置族版本（最新胜出）。 */
    @Override
    public void registerModelBinding(ModelBinding binding) {
        upsert(KIND_MODEL_BINDING, binding.itemId(), binding);
        synchronized (tenantImageLock) {
            modelBindings = plus(modelBindings, binding.itemId(), binding);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按租户读取模型绑定（热路径只读内存镜像）；未绑定返回 empty（回落平台静态路由）。 */
    @Override
    public Optional<ModelBinding> getModelBinding(String tenantId) {
        ensureTenantFresh();
        return Optional.ofNullable(modelBindings.get(tenantId));
    }

    /** 返回全部租户模型绑定（不可变快照）。 */
    @Override
    public List<ModelBinding> listModelBindings() {
        ensureTenantFresh();
        return List.copyOf(modelBindings.values());
    }

    /** 按租户移除模型绑定：删库 + 更新镜像 + 广播 + 递增租户配置族版本，该租户回落静态路由。 */
    @Override
    public void removeModelBinding(String tenantId) {
        delete(KIND_MODEL_BINDING, tenantId);
        synchronized (tenantImageLock) {
            modelBindings = minus(modelBindings, tenantId);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）Agent 长期权限规则集：落库 + 更新镜像 + 广播 + 递增 Agent 族版本（整份原子替换）。 */
    @Override
    public void registerPermissionRuleset(AgentPermissionRuleset ruleset) {
        upsert(KIND_PERMISSION_RULE, ruleset.itemId(), ruleset);
        permissionRulesets = plus(permissionRulesets, ruleset.itemId(), ruleset);
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 按 agentId 读取长期权限规则集（热路径只读内存镜像）；未设置返回 empty。 */
    @Override
    public Optional<AgentPermissionRuleset> getPermissionRuleset(String agentId) {
        ensureAgentFresh();
        return Optional.ofNullable(permissionRulesets.get(agentId));
    }

    /** 按 agentId 移除长期权限规则集：删库 + 更新镜像 + 广播 + 递增 Agent 族版本，回到无账本规则。 */
    @Override
    public void removePermissionRuleset(String agentId) {
        delete(KIND_PERMISSION_RULE, agentId);
        permissionRulesets = minus(permissionRulesets, agentId);
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 注册（覆盖）工作区规则：落库 + 更新镜像 + 广播 + 递增租户配置族版本。 */
    @Override
    public void registerAgentRule(AgentRule rule) {
        upsert(KIND_AGENT_RULE, rule.itemId(), rule);
        synchronized (tenantImageLock) {
            agentRules = plus(agentRules, rule.itemId(), rule);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 按租户 + 名称读取规则（热路径只读内存镜像）；未登记返回 empty。 */
    @Override
    public Optional<AgentRule> findAgentRule(String tenantId, String name) {
        ensureTenantFresh();
        return Optional.ofNullable(agentRules.get(tenantId + ":" + name));
    }

    /** 返回指定租户下的全部规则（按名称排序）。 */
    @Override
    public List<AgentRule> listAgentRules(String tenantId) {
        ensureTenantFresh();
        return agentRules.values().stream()
                .filter(rule -> rule.tenantId().equals(tenantId))
                .sorted(java.util.Comparator.comparing(AgentRule::name))
                .toList();
    }

    /** 移除规则：删库 + 更新镜像 + 广播 + 递增租户配置族版本。 */
    @Override
    public void removeAgentRule(String tenantId, String name) {
        String itemId = tenantId + ":" + name;
        delete(KIND_AGENT_RULE, itemId);
        synchronized (tenantImageLock) {
            agentRules = minus(agentRules, itemId);
        }
        broadcast(CrossInstanceEventType.TENANT_CONFIG_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_TENANT);
    }

    /** 注册（覆盖）自定义 Agent head：落库 + 更新镜像 + 广播 + 递增 Agent 族版本。 */
    @Override
    public void registerCustomAgent(CustomAgentDefinition definition) {
        upsert(KIND_CUSTOM_AGENT, definition.agentId(), definition);
        customAgents = plus(customAgents, definition.agentId(), definition);
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 按 agentId 读取自定义 Agent head（热路径只读内存镜像）；未知返回 empty。 */
    @Override
    public Optional<CustomAgentDefinition> findCustomAgent(String agentId) {
        ensureAgentFresh();
        return Optional.ofNullable(customAgents.get(agentId));
    }

    /** 列出指定租户下的全部自定义 Agent head（按 agentId 排序）。 */
    @Override
    public List<CustomAgentDefinition> listCustomAgents(String tenantId) {
        ensureAgentFresh();
        return customAgents.values().stream()
                .filter(definition -> definition.tenantId().equals(tenantId))
                .sorted(java.util.Comparator.comparing(CustomAgentDefinition::agentId))
                .toList();
    }

    /** 移除自定义 Agent head 与全部版本历史。 */
    @Override
    public void removeCustomAgent(String agentId) {
        for (CustomAgentVersion version : listCustomAgentVersions(agentId)) {
            delete(KIND_CUSTOM_AGENT_VERSION, version.itemId());
        }
        delete(KIND_CUSTOM_AGENT, agentId);
        customAgents = minus(customAgents, agentId);
        customAgentVersions = customAgentVersions.entrySet().stream()
                .filter(entry -> !entry.getKey().startsWith(agentId + ":v"))
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        java.util.Map.Entry::getKey, java.util.Map.Entry::getValue));
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        broadcast(CrossInstanceEventType.AGENT_REMOVED, java.util.Map.of("agentId", agentId));
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 追加自定义 Agent 版本历史行；同键同内容幂等，内容不同拒绝。 */
    @Override
    public void registerCustomAgentVersion(CustomAgentVersion version) {
        String existing = readOne(KIND_CUSTOM_AGENT_VERSION, version.itemId());
        if (existing != null) {
            CustomAgentVersion prior = parse(existing, CustomAgentVersion.class);
            if (prior.equals(version)) {
                return;
            }
            throw new IllegalArgumentException("自定义 Agent 版本内容不可变（同版本内容不同）: " + version.itemId());
        }
        upsert(KIND_CUSTOM_AGENT_VERSION, version.itemId(), version);
        customAgentVersions = plus(customAgentVersions, version.itemId(), version);
        broadcast(CrossInstanceEventType.AGENT_DEF_CHANGED);
        bumpRevision(ConfigRevisionGate.GROUP_AGENT);
    }

    /** 列出指定自定义 Agent 的全部版本行（按版本号升序）。 */
    @Override
    public List<CustomAgentVersion> listCustomAgentVersions(String agentId) {
        ensureAgentFresh();
        return customAgentVersions.values().stream()
                .filter(version -> version.agentId().equals(agentId))
                .sorted(java.util.Comparator.comparingInt(CustomAgentVersion::version))
                .toList();
    }

    /**
     * 订阅失效事件：其它实例写入后，本实例从共享库重读对应类别镜像（最终一致）。
     * 返回订阅句柄供关闭时释放；standalone（eventBus 为 null）返回 no-op。
     */
    public AutoCloseable subscribeInvalidation() {
        if (eventBus == null) {
            return () -> {};
        }
        java.util.List<reactor.core.Disposable> handles = new ArrayList<>();
        reactor.core.Disposable agentHandle = eventBus.subscribe(CrossInstanceEventType.AGENT_DEF_CHANGED,
                e -> reloadAgentAndFragmentImage());
        reactor.core.Disposable tenantHandle = eventBus.subscribe(CrossInstanceEventType.TENANT_CONFIG_CHANGED,
                e -> reloadTenantImage());
        if (agentHandle != null) {
            handles.add(agentHandle);
        }
        if (tenantHandle != null) {
            handles.add(tenantHandle);
        }
        this.invalidationHandles = handles;
        return () -> handles.forEach(reactor.core.Disposable::dispose);
    }

    /** 失效回调：从 PostgreSQL 重载 Agent 定义与配置片段镜像。 */
    private void reloadAgentAndFragmentImage() {
        agentSpecs = loadAll(KIND_AGENT_SPEC, AgentSpec.class, s -> s.identity().agentId());
        permissionRulesets = loadAll(KIND_PERMISSION_RULE,
                AgentPermissionRuleset.class,
                AgentPermissionRuleset::itemId);
        fragments = loadAll(KIND_FRAGMENT, ConfigFragment.class, ConfigFragment::id);
        customAgents = loadAll(KIND_CUSTOM_AGENT, CustomAgentDefinition.class,
                CustomAgentDefinition::agentId);
        customAgentVersions = loadAll(KIND_CUSTOM_AGENT_VERSION, CustomAgentVersion.class,
                CustomAgentVersion::itemId);
    }

    /** 失效回调：从 PostgreSQL 重载租户族并整体替换快照（原子可见、与写互斥）。 */
    private void reloadTenantImage() {
        TenantImage fresh = loadTenantImage();
        Map<String, TenantQuotaConfig> freshTenantQuota = loadAll(KIND_TENANT_QUOTA, TenantQuotaConfig.class,
                TenantQuotaConfig::itemId);
        Map<String, UserQuotaConfig> freshUserQuota = loadAll(KIND_USER_QUOTA, UserQuotaConfig.class,
                UserQuotaConfig::itemId);
        Map<String, OrgQuotaConfig> freshOrgQuota = loadAll(KIND_ORG_QUOTA, OrgQuotaConfig.class,
                OrgQuotaConfig::itemId);
        Map<String, io.yunxi.definition.AiScenePolicy> freshAiScenePolicy = loadAll(KIND_AI_SCENE_POLICY,
                io.yunxi.definition.AiScenePolicy.class, io.yunxi.definition.AiScenePolicy::itemId);
        Map<String, io.yunxi.definition.AiBudgetConfig> freshAiBudget = loadAll(KIND_AI_BUDGET,
                io.yunxi.definition.AiBudgetConfig.class, io.yunxi.definition.AiBudgetConfig::itemId);
        Map<String, ModelCatalogEntry> freshModelCatalog = loadAll(KIND_MODEL_CATALOG,
                ModelCatalogEntry.class, ModelCatalogEntry::itemId);
        Map<String, ModelBinding> freshModelBindings = loadAll(KIND_MODEL_BINDING,
                ModelBinding.class, ModelBinding::itemId);
        Map<String, AgentRule> freshAgentRules = loadAll(KIND_AGENT_RULE,
                AgentRule.class, AgentRule::itemId);
        synchronized (tenantImageLock) {
            tenantImage = fresh;
            tenantQuotaConfigs = freshTenantQuota;
            userQuotaConfigs = freshUserQuota;
            orgQuotaConfigs = freshOrgQuota;
            aiScenePolicies = freshAiScenePolicy;
            aiBudgetConfigs = freshAiBudget;
            modelCatalog = freshModelCatalog;
            modelBindings = freshModelBindings;
            agentRules = freshAgentRules;
        }
    }

    /** 原子插入申请单；同 requestId 已存在时返回 false 且不覆盖。 */
    @Override
    public boolean insertRequestIfAbsent(ApplicationRegistrationRequest request) {
        String json = write(request);
        String ts = java.time.Instant.now().toString();
        java.util.concurrent.atomic.AtomicBoolean inserted = new java.util.concurrent.atomic.AtomicBoolean(false);
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            ConfigCenterMapper mapper = session.getMapper(ConfigCenterMapper.class);
            int n = mapper.insertIfAbsent(table, KIND_ONBOARDING_REQUEST, request.requestId(), json, ts);
            if (n > 0) {
                mapper.appendChange(table, KIND_ONBOARDING_REQUEST, request.requestId(), "UPSERT", ts);
                inserted.set(true);
            }
            session.commit();
        } catch (RuntimeException e) {
            throw new IllegalStateException("原子写入申请单失败 id=" + request.requestId() + ": " + e.getMessage(), e);
        }
        return inserted.get();
    }

    /** 按申请单号直读 PostgreSQL 真相源。 */
    @Override
    public Optional<ApplicationRegistrationRequest> getRequest(String requestId) {
        String json = readOne(KIND_ONBOARDING_REQUEST, requestId);
        return json == null ? Optional.empty() : Optional.of(parse(json, ApplicationRegistrationRequest.class));
    }

    /** 列示全部申请单（按创建时间倒序）。 */
    @Override
    public List<ApplicationRegistrationRequest> listRequests() {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return session.getMapper(ConfigCenterMapper.class).loadAll(table, KIND_ONBOARDING_REQUEST).stream()
                    .map(json -> parse(json, ApplicationRegistrationRequest.class))
                    .sorted(Comparator.comparing(ApplicationRegistrationRequest::createdAt).reversed())
                    .toList();
        }
    }

    /** 仅当既有申请单状态等于期望状态时原子替换（防并发重复审批）。 */
    @Override
    public boolean compareAndSetRequestStatus(String requestId, ApplicationRegistrationStatus expected,
            ApplicationRegistrationRequest updated) {
        String json = write(updated);
        String ts = java.time.Instant.now().toString();
        java.util.concurrent.atomic.AtomicBoolean changed = new java.util.concurrent.atomic.AtomicBoolean(false);
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            ConfigCenterMapper mapper = session.getMapper(ConfigCenterMapper.class);
            int n = mapper.upsertRequestIfStatus(table, KIND_ONBOARDING_REQUEST, requestId, json, ts,
                    expected.name());
            if (n > 0) {
                mapper.appendChange(table, KIND_ONBOARDING_REQUEST, requestId, "UPSERT", ts);
                changed.set(true);
            }
            session.commit();
        } catch (RuntimeException e) {
            throw new IllegalStateException("原子流转申请单失败 id=" + requestId + ": " + e.getMessage(), e);
        }
        return changed.get();
    }

    /** 保存或重签领取令牌（仅存 hash，不存明文）。 */
    @Override
    public void saveClaimToken(ApplicationClaimToken token) {
        upsert(KIND_ONBOARDING_CLAIM, token.requestId(), token);
    }

    /** 按申请单号读取领取令牌。 */
    @Override
    public Optional<ApplicationClaimToken> getClaimToken(String requestId) {
        String json = readOne(KIND_ONBOARDING_CLAIM, requestId);
        return json == null ? Optional.empty() : Optional.of(parse(json, ApplicationClaimToken.class));
    }

    /** 仅当令牌未消费且 hash 匹配时原子标记消费（防并发重复领取）。 */
    @Override
    public boolean consumeClaimToken(String requestId, String tokenHash) {
        ApplicationClaimToken current = getClaimToken(requestId).orElse(null);
        if (current == null || current.consumed() || !MessageDigest.isEqual(
                tokenHash.getBytes(StandardCharsets.UTF_8),
                current.tokenHash().getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        String json = write(current.consume());
        String ts = java.time.Instant.now().toString();
        java.util.concurrent.atomic.AtomicBoolean consumed = new java.util.concurrent.atomic.AtomicBoolean(false);
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            ConfigCenterMapper mapper = session.getMapper(ConfigCenterMapper.class);
            int n = mapper.consumeClaimTokenIfUnused(table, KIND_ONBOARDING_CLAIM, requestId, json, ts, tokenHash);
            if (n > 0) {
                mapper.appendChange(table, KIND_ONBOARDING_CLAIM, requestId, "UPSERT", ts);
                consumed.set(true);
            }
            session.commit();
        } catch (RuntimeException e) {
            throw new IllegalStateException("原子消费领取令牌失败 id=" + requestId + ": " + e.getMessage(), e);
        }
        return consumed.get();
    }

    /**
     * 释放失效订阅与连接池。Spring 对 {@code @Bean} 返回对象默认推断 {@code close()} 作为销毁回调，
     * 本实例持有的 HikariDataSource 由此被关闭，避免应用关闭时连接池线程泄漏。
     */
    @Override
    public void close() {
        invalidationHandles.forEach(reactor.core.Disposable::dispose);
        if (dataSource instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("[ConfigCenter] 关闭数据库连接池失败: {}", e.getMessage());
            }
        }
    }
}
