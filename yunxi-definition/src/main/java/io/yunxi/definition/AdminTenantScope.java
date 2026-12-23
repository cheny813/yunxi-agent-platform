package io.yunxi.definition;

/** 定义平面。管理员账号的数据权限范围：全租户或白名单租户。 */
public enum AdminTenantScope {
    /** 可见全部租户的数据。 */
    ALL,
    /** 仅可见 {@code allowedTenantIds} 中租户的数据。 */
    LIST
}
