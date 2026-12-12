package io.yunxi.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 应用平面。平台安全配置属性。
 *
 * <p>默认用户名 {@code admin}；密码必须由运维通过 {@code yunxi.security.user-password}
 * （或环境变量 {@code YUNXI_SECURITY_USER_PASSWORD}）显式设置，缺省时平台拒绝启动，避免携带默认口令上线。
 */
@ConfigurationProperties(prefix = "yunxi.security")
public class SecurityProperties {

    /** 访问平台的用户名。 */
    private String userName = "admin";

    /** 访问平台的口令；必须由运维显式配置，禁止留空。 */
    private String userPassword;

    /**
     * 启动期重置管理员凭证：true 且配置口令齐备时覆盖数据库中的管理员口令（口令找回通道）。
     * 默认 false：数据库为准，配置口令只在库中无凭证时作首启播种种子。
     */
    private boolean resetAdminCredential = false;

    /**
     * 应用凭证轮换的 GRACE 宽限窗口（分钟）：轮换时旧密钥转 GRACE 并带过期时间，到期由
     * 凭证过期扫描自动转 REVOKED（验签随之拒绝）。默认 1440（24 小时）；<=0 表示宽限期无界，
     * 旧密钥只能经 DELETE 端点显式撤销。
     */
    private int credentialGraceMinutes = 1440;

    /** 默认构造器：用户名取默认值 admin，口令留空待运维配置。 */
    public SecurityProperties() {
    }

    /** 返回访问平台的用户名。 */
    public String getUserName() {
        return userName;
    }

    /** 设置访问平台的用户名。 */
    public void setUserName(String userName) {
        this.userName = userName;
    }

    /** 返回访问平台的口令。 */
    public String getUserPassword() {
        return userPassword;
    }

    /** 设置访问平台的口令。 */
    public void setUserPassword(String userPassword) {
        this.userPassword = userPassword;
    }

    /** 返回是否在启动期重置管理员凭证。 */
    public boolean isResetAdminCredential() {
        return resetAdminCredential;
    }

    /** 设置是否在启动期重置管理员凭证。 */
    public void setResetAdminCredential(boolean resetAdminCredential) {
        this.resetAdminCredential = resetAdminCredential;
    }

    /** 返回凭证轮换 GRACE 宽限窗口（分钟）；<=0 表示宽限期无界。 */
    public int getCredentialGraceMinutes() {
        return credentialGraceMinutes;
    }

    /** 设置凭证轮换 GRACE 宽限窗口（分钟）。 */
    public void setCredentialGraceMinutes(int credentialGraceMinutes) {
        this.credentialGraceMinutes = credentialGraceMinutes;
    }
}
