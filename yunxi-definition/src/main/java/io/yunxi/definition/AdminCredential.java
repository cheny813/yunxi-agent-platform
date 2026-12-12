package io.yunxi.definition;

/**
 * 定义平面。平台管理员账号凭证：口令只存 BCrypt 哈希，明文不落库、不落配置、不进审计。
 *
 * @param username     管理员用户名
 * @param passwordHash 口令的 BCrypt 哈希
 * @param updatedAt    最近一次口令变更时刻（ISO-8601）
 */
public record AdminCredential(
        String username,
        String passwordHash,
        String updatedAt) {
}
