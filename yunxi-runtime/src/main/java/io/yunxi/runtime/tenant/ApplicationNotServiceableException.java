package io.yunxi.runtime.tenant;

import io.yunxi.definition.ApplicationStatus;

/**
 * 应用不可服务异常。当应用注册状态处于 {@link ApplicationStatus#SUSPENDED} 或
 * {@link ApplicationStatus#ARCHIVED} 时，准入闸门
 * {@link TenantLifecycleService#admit(String, String)} 抛出，用于 fail-closed 拒绝该应用发起的请求，
 * 实现「应用停用即时生效」。
 */
public class ApplicationNotServiceableException extends RuntimeException {

    /** 被拒绝的应用标识。 */
    private final String appId;
    /** 判定时观察到的应用状态，决定不可服务的原因。 */
    private final ApplicationStatus status;

    /** 按应用标识与不可服务状态构造异常。 */
    public ApplicationNotServiceableException(String appId, ApplicationStatus status) {
        super("application '" + appId + "' is not serviceable (status=" + status + ")");
        this.appId = appId;
        this.status = status;
    }

    /** 返回被拒绝的应用标识。 */
    public String getAppId() {
        return appId;
    }

    /** 返回判定时观察到的应用状态。 */
    public ApplicationStatus getStatus() {
        return status;
    }
}
