package io.yunxi.definition;

import java.util.List;

/** 定义平面。管理端菜单权限码清单：与前端路由 path 一一对应，是菜单授权的稳定标识。 */
public final class AdminMenuCatalog {

    /** 表示拥有全部菜单权限的通配码。 */
    public static final String ALL = "*";

    /** 全部可授权菜单码（前端路由 path）。 */
    public static final List<String> CODES = List.of(
            "/concepts", "/applications", "/applications/:appId/credentials",
            "/tenants", "/quota", "/orgs", "/prices", "/bills", "/usage",
            "/identity-links", "/workspace-config", "/model-catalog",
            "/model-bindings", "/model-routing", "/resilience", "/durable-cutover",
            "/jev-policy", "/database", "/deployment-config", "/audit", "/traces", "/diagnostics",
            "/metrics", "/scheduled-runs", "/system", "/users", "/account");

    private AdminMenuCatalog() {
    }

    /** 判定给定菜单码是否合法（通配码不属于具体菜单）。 */
    public static boolean isKnown(String code) {
        return code != null && CODES.contains(code);
    }
}
