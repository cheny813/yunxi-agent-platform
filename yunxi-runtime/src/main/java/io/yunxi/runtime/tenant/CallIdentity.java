package io.yunxi.runtime.tenant;

/**
 * 调用身份值对象：一次入站请求"谁在调用"的完整身份。
 *
 * <p>与 {@link TenantResolver}（只解析 tenantId 的纯函数）分层：本对象是身份抽象的载体，
 * 由 {@link TenantIdentityResolver} 从入站头解析。三个字段对应三类身份：
 * <ul>
 *   <li>{@code tenantId}——租户（机构），决定数据隔离键空间；</li>
 *   <li>{@code userId}——终端用户，由 IdP JWT 的 {@code sub} 提供；</li>
 *   <li>{@code appId}——调用方应用，由 JWT 的 {@code azp} 提供；本地开发裸头无此值时为空串占位。</li>
 * </ul>
 */
public record CallIdentity(
        /** 租户标识，决定数据隔离键空间。 */
        String tenantId,
        /** 终端用户标识，来自 IdP JWT 的 sub。 */
        String userId,
        /** 调用方应用标识，来自 JWT 的 azp；本地开发裸头无此值时为空串。 */
        String appId) {
}
