package io.yunxi.example.nutritionist.bff;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 后端代理服务的可配置参数。
 */
@ConfigurationProperties(prefix = "yunxi.bff")
public class BffProperties {

    /** 后端平台根地址，代理请求会拼接到该地址。 */
    private String baseUrl = "http://localhost:40001";
    /** 平台应用标识，作为请求头写入上游。 */
    private String appId = "";
    /** 平台密钥标识，作为请求头写入上游。 */
    private String keyId = "";
    /** 平台密钥本体，仅通过进程环境注入，不写入仓库文件。 */
    private String secret = "";
    /** 是否签发终端用户断言；关闭时上游不接收伪造身份。 */
    private boolean endUserAssertionEnabled = true;
    /** 读取终端用户标识的请求头名称。 */
    private String allowedUserHeader = "X-End-User";
    /** 自报机构 ID（服务端配置，未验签，仅进平台观测表与下拉展示）。 */
    private String reportedOrgId = "";
    /** 自报机构展示名（服务端配置，未验签）。 */
    private String reportedOrgName = "";
    /** 自报用户展示名（服务端配置，未验签）。 */
    private String reportedUserName = "";
    /** BFF 监听端口。 */
    private int port = 8081;
    /** 会话目录持久化路径，为空时仅保存在进程内。 */
    private String sessionStorePath;

    /** 读取后端平台根地址。 */
    public String getBaseUrl() {
        return baseUrl;
    }

    /** 设置后端平台根地址。 */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    /** 读取平台应用标识。 */
    public String getAppId() {
        return appId;
    }

    /** 设置平台应用标识。 */
    public void setAppId(String appId) {
        this.appId = appId;
    }

    /** 读取平台密钥标识。 */
    public String getKeyId() {
        return keyId;
    }

    /** 设置平台密钥标识。 */
    public void setKeyId(String keyId) {
        this.keyId = keyId;
    }

    /** 读取平台密钥本体。 */
    public String getSecret() {
        return secret;
    }

    /** 设置平台密钥本体。 */
    public void setSecret(String secret) {
        this.secret = secret;
    }

    /** 读取终端用户断言开关。 */
    public boolean isEndUserAssertionEnabled() {
        return endUserAssertionEnabled;
    }

    /** 设置终端用户断言开关。 */
    public void setEndUserAssertionEnabled(boolean endUserAssertionEnabled) {
        this.endUserAssertionEnabled = endUserAssertionEnabled;
    }

    /** 读取终端用户标识请求头名称。 */
    public String getAllowedUserHeader() {
        return allowedUserHeader;
    }

    /** 设置终端用户标识请求头名称。 */
    public void setAllowedUserHeader(String allowedUserHeader) {
        this.allowedUserHeader = allowedUserHeader;
    }

    /** 读取自报机构 ID。 */
    public String getReportedOrgId() {
        return reportedOrgId;
    }

    /** 设置自报机构 ID。 */
    public void setReportedOrgId(String reportedOrgId) {
        this.reportedOrgId = reportedOrgId;
    }

    /** 读取自报机构展示名。 */
    public String getReportedOrgName() {
        return reportedOrgName;
    }

    /** 设置自报机构展示名。 */
    public void setReportedOrgName(String reportedOrgName) {
        this.reportedOrgName = reportedOrgName;
    }

    /** 读取自报用户展示名。 */
    public String getReportedUserName() {
        return reportedUserName;
    }

    /** 设置自报用户展示名。 */
    public void setReportedUserName(String reportedUserName) {
        this.reportedUserName = reportedUserName;
    }

    /** 读取 BFF 监听端口。 */
    public int getPort() {
        return port;
    }

    /** 设置 BFF 监听端口。 */
    public void setPort(int port) {
        this.port = port;
    }

    /** 读取会话目录持久化路径。 */
    public String getSessionStorePath() {
        return sessionStorePath;
    }

    /** 设置会话目录持久化路径。 */
    public void setSessionStorePath(String sessionStorePath) {
        this.sessionStorePath = sessionStorePath;
    }

    /** 启动时校验凭证完整性；缺失即拒绝启动，不降级为弱身份。 */
    @PostConstruct
    public void validate() {
        if (isBlank(appId) || isBlank(keyId) || isBlank(secret)) {
            throw new IllegalStateException(
                    "缺少 Java BFF 凭证：请在 BFF 进程环境设置 YUNXI_BFF_APP_ID / YUNXI_BFF_KEY_ID / YUNXI_BFF_SECRET");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
