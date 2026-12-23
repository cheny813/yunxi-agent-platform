package io.yunxi.definition;

/** 定义平面。平台管理员账号状态：停用账号拒绝认证，删除账号从真相源移除。 */
public enum AdminAccountStatus {
    /** 正常可用。 */
    ACTIVE,
    /** 已停用：认证路径拒绝，凭证保留可重新启用。 */
    DISABLED
}
