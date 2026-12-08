package io.yunxi.definition;

/**
 * 第三方应用生命周期状态（状态机）。
 *
 * <ul>
 *   <li>{@code ACTIVE}：正常服务；</li>
 *   <li>{@code SUSPENDED}：已停用，准入闸门拒绝该应用发起的新请求（已签发凭证即时失效）；</li>
 *   <li>{@code ARCHIVED}：已退役，拒绝服务。</li>
 * </ul>
 */
public enum ApplicationStatus {
    /** 正常服务。 */
    ACTIVE,
    /** 已停用：准入闸门拒绝新请求（已签发凭证即时失效）。 */
    SUSPENDED,
    /** 已退役：拒绝服务。 */
    ARCHIVED
}
