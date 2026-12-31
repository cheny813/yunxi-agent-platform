package io.yunxi.app.admin;

import io.yunxi.runtime.tenant.TenantConfig;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 部署配置只读展示端点（管理员职责）：连接参数、身份模式、集群形态等 bootstrap-only 配置的
 * 当前生效值与来源。
 *
 * <p>这类配置是平台引导期依赖（PostgreSQL 连接参数更是 ConfigCenter 自身的依赖，先有库才有
 * 配置中心），不存在「写入配置中心 + 启动读取」的形态，也不支持热改；本端点无写路径，运维
 * 修改须落在部署配置（环境变量 / {@code config/*.yml} 片段）中并重启生效。敏感值（密码、密钥）
 * 一律掩码，不向管理端回显明文。
 */
@RestController
@RequestMapping("/v1/admin/bootstrap-config")
public class BootstrapConfigController {

    /** 只读口径说明，随响应返回供前端展示。 */
    public static final String NOTE =
            "只读展示：连接参数 / 身份模式等引导期配置不支持管理端热改，修改须落在部署配置"
                    + "（环境变量或 config/*.yml 片段）中并重启生效。敏感值已掩码。";

    /** 注入 Spring 环境与租户配置构造只读控制器。 */
    public BootstrapConfigController(Environment environment, TenantConfig tenantConfig) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.tenantConfig = Objects.requireNonNull(tenantConfig, "tenantConfig");
    }

    private final Environment environment;
    private final TenantConfig tenantConfig;

    /** 当前生效的分组配置与只读口径说明。 */
    @GetMapping
    public Map<String, Object> get() {
        List<Map<String, Object>> groups = List.of(
                group("PostgreSQL（ConfigCenter 真相源）", List.of(
                        item("POSTGRES_JDBC_URL", "JDBC URL",
                                env("POSTGRES_JDBC_URL", "spring.datasource.postgres.jdbc-url", "yunxi.config.postgres.jdbc-url",
                                        "jdbc:postgresql://localhost:5432/yunxi_agent_platform"),
                                sourceOfReal("POSTGRES_JDBC_URL"), false),
                        item("POSTGRES_USER", "用户",
                                env("POSTGRES_USER", "yunxi.config.postgres.jdbc-user", null, "postgres"),
                                sourceOfReal("POSTGRES_USER"), false),
                        item("POSTGRES_PASSWORD", "密码",
                                setOrMasked("POSTGRES_PASSWORD"), sourceOfReal("POSTGRES_PASSWORD"), true))),
                group("Redis 连接", List.of(
                        item("REDIS_HOST", "主机",
                                env("REDIS_HOST", "spring.data.redis.host", null, "127.0.0.1"),
                                sourceOfReal("REDIS_HOST"), false),
                        item("REDIS_PORT", "端口",
                                env("REDIS_PORT", "spring.data.redis.port", null, "6379"),
                                sourceOfReal("REDIS_PORT"), false),
                        item("REDIS_DATABASE", "数据库",
                                env("REDIS_DATABASE", "spring.data.redis.database", null, "0"),
                                sourceOfReal("REDIS_DATABASE"), false),
                        item("REDIS_PASSWORD", "密码",
                                setOrMasked("REDIS_PASSWORD"), sourceOfReal("REDIS_PASSWORD"), true),
                        item("SPRING_DATA_REDIS_CLUSTER_NODES", "Cluster 节点",
                                env("SPRING_DATA_REDIS_CLUSTER_NODES", null, null, "（未启用 Cluster）"),
                                sourceOfReal("SPRING_DATA_REDIS_CLUSTER_NODES"), false))),
                group("身份鉴权", List.of(
                        item("yunxi.identity.mode", "身份模式",
                                property("yunxi.identity.mode", "dev"),
                                sourceOfReal("YUNXI_IDENTITY_MODE"), false),
                        item("YUNXI_JWT_ISSUER", "JWT issuer",
                                setOrMasked("YUNXI_JWT_ISSUER"), sourceOfReal("YUNXI_JWT_ISSUER"), true),
                        item("YUNXI_JWT_JWKS_URL", "JWKS URL",
                                propertyOrUnset("YUNXI_JWT_JWKS_URL", "yunxi.identity.jwt-jwks-url"),
                                sourceOfReal("YUNXI_JWT_JWKS_URL"), false))),
                group("部署形态", List.of(
                        item("yunxi.cluster.mode", "集群模式",
                                property("yunxi.cluster.mode", "standalone"),
                                "default", false),
                        item("yunxi.cluster.key-prefix", "Redis 键前缀",
                                property("yunxi.cluster.key-prefix", "yunxi:"),
                                sourceOfReal("YUNXI_CLUSTER_KEY_PREFIX"), false),
                        item("server.port", "服务端口",
                                property("server.port", "8080"),
                                "default", false),
                        item("yunxi.config.backend", "ConfigCenter 后端",
                                property("yunxi.config.backend", "postgres"),
                                "default", false))),
                group("租户归属", List.of(
                        item("yunxi.tenant.enabled", "多租户轴开关",
                                String.valueOf(tenantConfig.enabled()), "default", false),
                        item("yunxi.tenant.default-tenant", "默认租户",
                                tenantConfig.defaultTenant(), "default", false))));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("groups", groups);
        result.put("defaultTenant", tenantConfig.defaultTenant());
        result.put("tenantEnabled", tenantConfig.enabled());
        result.put("platformTenantId", environment.getProperty(
                "yunxi.billing.platform-tenant-id", "yunxi-platform"));
        result.put("note", NOTE);
        return result;
    }

    /** 环境变量注入的值优先，否则取属性绑定值，再否则取片段默认值；均无返回未设置占位。 */
    private String env(String envKey, String propertyKey, String altPropertyKey, String defaultValue) {
        String fromEnv = System.getenv(envKey);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        if (propertyKey != null) {
            String value = environment.getProperty(propertyKey);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        if (altPropertyKey != null) {
            String value = environment.getProperty(altPropertyKey);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return defaultValue;
    }

    /** 纯属性读取（无环境变量来源）：未配置返回未设置占位。 */
    private String property(String key, String defaultValue) {
        String value = environment.getProperty(key);
        return value == null || value.isBlank() ? defaultValue : value;
    }

    /** 环境变量驱动的可空展示项：未设置时明确标注。 */
    private String propertyOrUnset(String envKey, String propertyKey) {
        String fromEnv = System.getenv(envKey);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        String value = environment.getProperty(propertyKey);
        return value == null || value.isBlank() ? "（未设置）" : value;
    }

    /** 敏感条目：不回显值，仅区分已设置（掩码）与未设置。 */
    private String setOrMasked(String envKey) {
        return maskOrUnset(System.getenv(envKey));
    }

    /** 掩码纯函数：有值即掩码为 ******，空值按未设置展示；明文永不进入响应。 */
    static String maskOrUnset(String value) {
        return value == null || value.isBlank() ? "（未设置）" : "******";
    }

    /** 来源推断的纯函数入口（可测）：provider 返回环境变量值或 null。 */
    static String sourceOf(Function<String, String> envReader) {
        return envReader.apply("") != null ? "environment" : "default";
    }

    /** 真实环境变量来源推断。 */
    static String sourceOfReal(String envKey) {
        return System.getenv(envKey) != null ? "environment" : "default";
    }

    /** 固定形状条目（key/label/value/source/masked），前端契约稳定。 */
    static Map<String, Object> item(String key, String label, String value, String source, boolean masked) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("label", label);
        item.put("value", value);
        item.put("source", source);
        item.put("masked", masked);
        return item;
    }

    /** 固定形状分组（title/items）。 */
    private static Map<String, Object> group(String title, List<Map<String, Object>> items) {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("title", title);
        group.put("items", items);
        return group;
    }
}
