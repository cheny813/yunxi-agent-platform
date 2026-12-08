package io.yunxi.runtime.skill;

import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.AgentSkillRepositoryInfo;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 技能租户路由仓库：把请求期的租户维度（{@link TenantContext}，五协议入口 admit 后绑定）
 * 映射为框架原生技能 scope（namespace），把读写委托到对应租户的后端仓库实例。
 *
 * <p>框架契约（AgentSkillRepository javadoc）：每个后端实例只管一个 scope，scope 由后端
 * 原生句柄表达（JDBC 即 namespace 列）；多 scope 组合推荐"每 scope 一实例"。而 yunxi 的
 * agent 布建按 agentId 全量静态注册（无租户维度），租户只在请求期存在——本适配层即
 * "请求期选择 scope"的组合器：按租户惰性构造后端实例并缓存，每个方法调用解析当前租户
 * 后路由。
 *
 * <p>fail-open 语义：无租户上下文（MUSE 后台演进等无请求场景）或租户 ID 含框架
 * namespace 非法字符（框架构造器会抛 IllegalArgumentException）时，落默认 scope，
 * 绝不因租户维度缺失拒绝读写。
 *
 * <p>团队 Git 与内置 classpath 层不参与本路由（平台级共享资产），由装配层各自挂载。
 */
public final class TenantRoutingSkillRepository implements AgentSkillRepository {

    /** 日志器，记录租户 ID 非法时回退默认 scope 及仓库关闭失败告警。 */
    private static final Logger log = LoggerFactory.getLogger(TenantRoutingSkillRepository.class);

    /** 默认 scope：与框架 {@code JdbcAgentSkillRepository} 的默认 namespace 一致，无租户上下文时使用。 */
    public static final String DEFAULT_NAMESPACE = "default";

    /** 框架 namespace 允许的最大长度（JdbcAgentSkillRepository 校验口径的镜像）。 */
    private static final int MAX_NAMESPACE_LENGTH = 64;

    /** 后端工厂：按 namespace 构造对应 scope 的框架技能仓库实例。 */
    private final Function<String, AgentSkillRepository> backendFactory;
    /** namespace 到后端仓库实例的缓存，key 为 scope、value 为该 scope 的仓库实例。 */
    private final ConcurrentHashMap<String, AgentSkillRepository> backends = new ConcurrentHashMap<>();
    /** 默认 scope，无租户上下文或租户 ID 非法时路由到此 namespace。 */
    private final String defaultNamespace;
    /** 可写标志：true 表示允许写入，切换时同步到全部已构造的后端仓库。 */
    private volatile boolean writeable = true;

    /** 以默认 namespace 构造路由仓库。 */
    public TenantRoutingSkillRepository(Function<String, AgentSkillRepository> backendFactory) {
        this(backendFactory, DEFAULT_NAMESPACE);
    }

    /** 以指定默认 namespace 构造路由仓库。 */
    public TenantRoutingSkillRepository(
            Function<String, AgentSkillRepository> backendFactory, String defaultNamespace) {
        this.backendFactory = java.util.Objects.requireNonNull(backendFactory, "backendFactory");
        this.defaultNamespace = java.util.Objects.requireNonNull(defaultNamespace, "defaultNamespace");
    }

    /** 按当前租户 scope 读取单个技能。 */
    @Override
    public AgentSkill getSkill(String name) {
        return resolveBackend().getSkill(name);
    }

    /** 列出当前租户 scope 下的全部技能名。 */
    @Override
    public List<String> getAllSkillNames() {
        return resolveBackend().getAllSkillNames();
    }

    /** 列出当前租户 scope 下的全部技能。 */
    @Override
    public List<AgentSkill> getAllSkills() {
        return resolveBackend().getAllSkills();
    }

    /** 保存技能到当前租户 scope；force 语义交给后端仓库。 */
    @Override
    public boolean save(List<AgentSkill> skills, boolean force) {
        return resolveBackend().save(skills, force);
    }

    /** 从当前租户 scope 删除指定技能。 */
    @Override
    public boolean delete(String skillName) {
        return resolveBackend().delete(skillName);
    }

    /** 判断当前租户 scope 下是否存在指定技能。 */
    @Override
    public boolean skillExists(String skillName) {
        return resolveBackend().skillExists(skillName);
    }

    /** 返回当前租户 scope 后端仓库的信息。 */
    @Override
    public AgentSkillRepositoryInfo getRepositoryInfo() {
        return resolveBackend().getRepositoryInfo();
    }

    /** 返回当前租户 scope 后端仓库的来源标识。 */
    @Override
    public String getSource() {
        return resolveBackend().getSource();
    }

    /** 设置可写标志并同步到全部已构造的后端仓库。 */
    @Override
    public void setWriteable(boolean writeable) {
        this.writeable = writeable;
        for (AgentSkillRepository backend : backends.values()) {
            backend.setWriteable(writeable);
        }
    }

    /** 返回本路由仓库的可写标志。 */
    @Override
    public boolean isWriteable() {
        return writeable;
    }

    /** 关闭全部已构造的后端仓库并清空缓存；单个关闭失败记 WARN 不影响其余。 */
    @Override
    public void close() {
        for (AgentSkillRepository backend : backends.values()) {
            try {
                backend.close();
            } catch (RuntimeException e) {
                log.warn("[skill] 租户技能仓库关闭失败: {}", e.getMessage());
            }
        }
        backends.clear();
    }

    /**
     * 解析当前租户并返回对应 scope 的后端仓库：无租户上下文或租户 ID 不满足框架
     * namespace 校验（[A-Za-z0-9._-]，长度 ≤64，非 "."/".."）时落默认 scope。
     */
    private AgentSkillRepository resolveBackend() {
        String tenant = TenantContext.current();
        String namespace = (tenant == null || tenant.isBlank()) ? defaultNamespace : tenant;
        if (!isValidNamespace(namespace)) {
            log.warn("[skill] 租户 ID 含非法 namespace 字符，路由退回默认 scope: {}", namespace);
            namespace = defaultNamespace;
        }
        return backends.computeIfAbsent(namespace, backendFactory);
    }

    /** 校验 namespace 是否满足框架约束：非空、长度 ≤64、非 "."/".."、仅含 [A-Za-z0-9._-]。 */
    private static boolean isValidNamespace(String namespace) {
        if (namespace.isEmpty() || namespace.length() > MAX_NAMESPACE_LENGTH
                || ".".equals(namespace) || "..".equals(namespace)) {
            return false;
        }
        for (int i = 0; i < namespace.length(); i++) {
            char c = namespace.charAt(i);
            if (!(c >= 'A' && c <= 'Z') && !(c >= 'a' && c <= 'z') && !(c >= '0' && c <= '9')
                    && c != '.' && c != '_' && c != '-') {
                return false;
            }
        }
        return true;
    }
}
