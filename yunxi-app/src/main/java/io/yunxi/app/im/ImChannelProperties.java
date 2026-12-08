package io.yunxi.app.im;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 渠道接入配置（yunxi.im.*）。通过 ChannelManager 收敛到统一 HarnessGateway 入口。
 * IM 类渠道复用 AgentScope-Java 原生 DingTalkChannel / WeComChannel / FeishuChannel（均有框架回调控制器，本模块显式声明 Bean）；
 * ChatUiChannel 为编程式渠道（进程内、无 HTTP 端点），仅经 ChannelManager 注册后供 yunxi 内部 Java 代码 / 集成测试
 * 直接驱动 Agent，不构成第二套 web 对话入口。
 *
 * <p>IM 渠道凭据经环境变量注入，不进仓库；chatui 无凭据、默认开启。</p>
 */
@ConfigurationProperties(prefix = "yunxi.im")
public class ImChannelProperties {

    /** IM 渠道未显式指定 agentId 时的默认路由 Agent（须已注册进 AguiAgentRegistry）。 */
    private String defaultAgentId = "example-assistant";

    /** 钉钉渠道配置。 */
    private final DingTalk dingtalk = new DingTalk();

    /** 企业微信同构于钉钉，经 ChannelManager 接入 AgentScope-Java 原生 WeComChannel。 */
    private final WeCom wecom = new WeCom();

    /** 飞书同构于钉钉 / 企业微信，经 ChannelManager 接入 AgentScope-Java 原生 FeishuChannel。 */
    private final Feishu feishu = new Feishu();

    /** 编程式渠道（进程内、无 HTTP 端点），经 ChannelManager 注册进 HarnessGateway；默认开启。 */
    private final ChatUi chatUi = new ChatUi();

    /** GitHub 同构于钉钉 / 企业微信 / 飞书，经 ChannelManager 接入 AgentScope-Java 原生 GitHubChannel。 */
    private final GitHub github = new GitHub();

    /** GitLab 同构于钉钉 / 企业微信 / 飞书 / GitHub，经 ChannelManager 接入 AgentScope-Java 原生 GitLabChannel。 */
    private final GitLab gitlab = new GitLab();

    /** 微信（iLink）同构于钉钉 / 企业微信 / 飞书 / GitHub / GitLab，经 ChannelManager 接入 AgentScope-Java 原生 WeixinChannel。 */
    private final Weixin weixin = new Weixin();

    /** 渠道身份归一治理（多渠道 → 平台统一身份）。默认不治理任何渠道（映射为空 = 全部透传）。 */
    private final Identity identity = new Identity();

    /** 返回默认路由 Agent ID。 */
    public String getDefaultAgentId() { return defaultAgentId; }
    /** 设置默认路由 Agent ID。 */
    public void setDefaultAgentId(String defaultAgentId) { this.defaultAgentId = defaultAgentId; }

    /** 返回钉钉渠道配置。 */
    public DingTalk getDingtalk() { return dingtalk; }

    /** 返回企业微信渠道配置。 */
    public WeCom getWecom() { return wecom; }

    /** 返回飞书渠道配置。 */
    public Feishu getFeishu() { return feishu; }

    /** 返回编程式 ChatUi 渠道配置。 */
    public ChatUi getChatUi() { return chatUi; }

    /** 返回 GitHub 渠道配置。 */
    public GitHub getGithub() { return github; }

    /** 返回 GitLab 渠道配置。 */
    public GitLab getGitlab() { return gitlab; }

    /** 返回微信（iLink）渠道配置。 */
    public Weixin getWeixin() { return weixin; }

    /** 返回渠道身份归一治理配置。 */
    public Identity getIdentity() { return identity; }

    /** 钉钉渠道配置（DingTalkChannel.fromProperties 的 rawProperties 来源）。 */
    public static class DingTalk {
        /** 是否启用钉钉渠道；默认关闭。 */
        private boolean enabled = false;
        /** 渠道 ID，默认 dingtalk。 */
        private String channelId = "dingtalk";
        /** 钉钉应用 AppKey（环境变量注入）。 */
        private String appKey;
        /** 钉钉应用 AppSecret（环境变量注入）。 */
        private String appSecret;
        /** 钉钉机器人 RobotCode。 */
        private String robotCode;
        /** http = 被动回调随响应回包；stream = 主动长连消费。本阶段用 http。 */
        private String mode = "http";
        /** 机器人配了「加密」时必填；mode=http 且未加密可为空。 */
        private String aesKey;

        /** 是否启用钉钉渠道。 */
        public boolean isEnabled() { return enabled; }
        /** 设置启用状态。 */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        /** 返回渠道 ID。 */
        public String getChannelId() { return channelId; }
        /** 设置渠道 ID。 */
        public void setChannelId(String channelId) { this.channelId = channelId; }
        /** 返回 AppKey。 */
        public String getAppKey() { return appKey; }
        /** 设置 AppKey。 */
        public void setAppKey(String appKey) { this.appKey = appKey; }
        /** 返回 AppSecret。 */
        public String getAppSecret() { return appSecret; }
        /** 设置 AppSecret。 */
        public void setAppSecret(String appSecret) { this.appSecret = appSecret; }
        /** 返回 RobotCode。 */
        public String getRobotCode() { return robotCode; }
        /** 设置 RobotCode。 */
        public void setRobotCode(String robotCode) { this.robotCode = robotCode; }
        /** 返回接入模式（http / stream）。 */
        public String getMode() { return mode; }
        /** 设置接入模式。 */
        public void setMode(String mode) { this.mode = mode; }
        /** 返回 AES 加密密钥。 */
        public String getAesKey() { return aesKey; }
        /** 设置 AES 加密密钥。 */
        public void setAesKey(String aesKey) { this.aesKey = aesKey; }
    }

    /** 企业微信渠道配置（WeComChannel.fromProperties 的 rawProperties 来源，与钉钉同构接线）。 */
    public static class WeCom {
        /** 是否启用企业微信渠道；默认关闭。 */
        private boolean enabled = false;
        /** 渠道 ID，默认 wecom。 */
        private String channelId = "wecom";
        /** 企业 ID（corpId）。 */
        private String corpid;
        /** 应用 secret（corpsecret，环境变量注入）。 */
        private String corpsecret;
        /** 应用 agentId。 */
        private String agentid;
        /** 回调校验 token。 */
        private String token;
        /** 回调消息加解密 AES key。 */
        private String aesKey;

        /** 是否启用企业微信渠道。 */
        public boolean isEnabled() { return enabled; }
        /** 设置启用状态。 */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        /** 返回渠道 ID。 */
        public String getChannelId() { return channelId; }
        /** 设置渠道 ID。 */
        public void setChannelId(String channelId) { this.channelId = channelId; }
        /** 返回企业 ID。 */
        public String getCorpid() { return corpid; }
        /** 设置企业 ID。 */
        public void setCorpid(String corpid) { this.corpid = corpid; }
        /** 返回应用 secret。 */
        public String getCorpsecret() { return corpsecret; }
        /** 设置应用 secret。 */
        public void setCorpsecret(String corpsecret) { this.corpsecret = corpsecret; }
        /** 返回应用 agentId。 */
        public String getAgentid() { return agentid; }
        /** 设置应用 agentId。 */
        public void setAgentid(String agentid) { this.agentid = agentid; }
        /** 返回回调校验 token。 */
        public String getToken() { return token; }
        /** 设置回调校验 token。 */
        public void setToken(String token) { this.token = token; }
        /** 返回 AES 加密密钥。 */
        public String getAesKey() { return aesKey; }
        /** 设置 AES 加密密钥。 */
        public void setAesKey(String aesKey) { this.aesKey = aesKey; }
    }

    /** 飞书渠道配置（FeishuChannel.fromProperties 的 rawProperties 来源，与钉钉 / 企微同构接线）。 */
    public static class Feishu {
        /** 是否启用飞书渠道；默认关闭。 */
        private boolean enabled = false;
        /** 渠道 ID，默认 feishu。 */
        private String channelId = "feishu";
        /** 飞书应用 appId（环境变量注入）。 */
        private String appId;
        /** 飞书应用 appSecret（环境变量注入）。 */
        private String appSecret;
        /** 配了 encrypt-key 即开启回调体加密（FeishuCrypto 用其作 HMAC 密钥，X-Lark-Signature 验签）。 */
        private String encryptKey;
        /** URL 校验握手（challenge）与事件鉴权（header.token）的校验令牌；飞书要求必填。 */
        private String verificationToken;

        /** 是否启用飞书渠道。 */
        public boolean isEnabled() { return enabled; }
        /** 设置启用状态。 */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        /** 返回渠道 ID。 */
        public String getChannelId() { return channelId; }
        /** 设置渠道 ID。 */
        public void setChannelId(String channelId) { this.channelId = channelId; }
        /** 返回 appId。 */
        public String getAppId() { return appId; }
        /** 设置 appId。 */
        public void setAppId(String appId) { this.appId = appId; }
        /** 返回 appSecret。 */
        public String getAppSecret() { return appSecret; }
        /** 设置 appSecret。 */
        public void setAppSecret(String appSecret) { this.appSecret = appSecret; }
        /** 返回回调体加密密钥。 */
        public String getEncryptKey() { return encryptKey; }
        /** 设置回调体加密密钥。 */
        public void setEncryptKey(String encryptKey) { this.encryptKey = encryptKey; }
        /** 返回校验令牌。 */
        public String getVerificationToken() { return verificationToken; }
        /** 设置校验令牌。 */
        public void setVerificationToken(String verificationToken) { this.verificationToken = verificationToken; }
    }

    /**
     * 编程式渠道配置（ChatUiChannel）。无凭据、无 HTTP 端点：仅经 ChannelManager 注册进 HarnessGateway，
     * 由 yunxi 内部 Java 代码 / 集成测试以 ChatUiChannel.send(...) 直接驱动 Agent。
     * 默认开启，不构成第二套 web 对话入口（浏览器 5173 仍走 yunxi 既有 web ingress / AG-UI 协议）。
     */
    public static class ChatUi {
        /** 是否启用编程式 ChatUi 渠道；默认开启。 */
        private boolean enabled = true;

        /** 是否启用 ChatUi 渠道。 */
        public boolean isEnabled() { return enabled; }
        /** 设置启用状态。 */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    /**
     * GitHub 渠道配置（代码托管平台 Issue / PR 机器人，非传统 IM）。
     * 凭据经环境变量注入，不进仓库。token 与 webhookSecret 为必填；apiBase 默认 https://api.github.com。
     * botUserLogin 留空时，启动期联网解析 bot 身份（best-effort，失败仅告警）。
     */
    public static class GitHub {
        /** 是否启用 GitHub 渠道；默认关闭。 */
        private boolean enabled = false;
        /** 渠道 ID，默认 github。 */
        private String channelId = "github";
        /** GitHub 访问 token（环境变量注入）。 */
        private String token;
        /** webhook 验签 secret（X-Hub-Signature-256）。 */
        private String webhookSecret;
        /** GitHub API 基址，默认 https://api.github.com。 */
        private String apiBase = "https://api.github.com";
        /** webhook 接收路径。 */
        private String webhookPath;
        /** bot 登录名；留空时启动期联网解析（best-effort）。 */
        private String botUserLogin;

        /** 是否启用 GitHub 渠道。 */
        public boolean isEnabled() { return enabled; }
        /** 设置启用状态。 */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        /** 返回渠道 ID。 */
        public String getChannelId() { return channelId; }
        /** 设置渠道 ID。 */
        public void setChannelId(String channelId) { this.channelId = channelId; }
        /** 返回访问 token。 */
        public String getToken() { return token; }
        /** 设置访问 token。 */
        public void setToken(String token) { this.token = token; }
        /** 返回 webhook secret。 */
        public String getWebhookSecret() { return webhookSecret; }
        /** 设置 webhook secret。 */
        public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
        /** 返回 API 基址。 */
        public String getApiBase() { return apiBase; }
        /** 设置 API 基址。 */
        public void setApiBase(String apiBase) { this.apiBase = apiBase; }
        /** 返回 webhook 路径。 */
        public String getWebhookPath() { return webhookPath; }
        /** 设置 webhook 路径。 */
        public void setWebhookPath(String webhookPath) { this.webhookPath = webhookPath; }
        /** 返回 bot 登录名。 */
        public String getBotUserLogin() { return botUserLogin; }
        /** 设置 bot 登录名。 */
        public void setBotUserLogin(String botUserLogin) { this.botUserLogin = botUserLogin; }
    }

    /**
     * GitLab 渠道配置（同构于 GitHub / 企业微信 / 飞书 / 钉钉）。
     *
     * <p>经 ChannelManager 接入 AgentScope-Java 原生 GitLabChannel（Webhook 驱动，Issue / MR 机器人），
     * 收敛到统一 HarnessGateway；框架 GitLabWebhookController 提供 webhook 端点
     * {@code POST /api/channels/gitlab/{channelId}/webhook}，真实性由 {@code X-Gitlab-Token} 头比对验签保证。
     * yunxi 仅显式声明 GitLabWebhookController Bean 并注入 YunxiChannelRuntimeContextResolver；
     * 渠道默认关闭，需经环境变量注入 {@code token} / {@code webhook-token} 后才在启动时注册。</p>
     *
     * <p>配置键与 AgentScope-Java {@code GitLabChannelProperties} 对齐：{@code token} / {@code webhookToken}
     * 为必填（fromProperties 校验非空），{@code apiBase} 默认 {@code https://gitlab.com/api/v4}。
     * GitLab 无 botUserLogin 概念（bot 身份由 token 启动期联网解析，best-effort 失败仅告警），故不暴露该字段。</p>
     */
    public static class GitLab {
        /** 是否启用 GitLab 渠道；默认关闭。 */
        private boolean enabled = false;
        /** 渠道 ID，默认 gitlab。 */
        private String channelId = "gitlab";
        /** GitLab 访问 token（环境变量注入，必填）。 */
        private String token;
        /** webhook 校验 token（X-Gitlab-Token，必填）。 */
        private String webhookToken;
        /** GitLab API 基址，默认 https://gitlab.com/api/v4。 */
        private String apiBase = "https://gitlab.com/api/v4";

        /** 是否启用 GitLab 渠道。 */
        public boolean isEnabled() { return enabled; }
        /** 设置启用状态。 */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        /** 返回渠道 ID。 */
        public String getChannelId() { return channelId; }
        /** 设置渠道 ID。 */
        public void setChannelId(String channelId) { this.channelId = channelId; }
        /** 返回访问 token。 */
        public String getToken() { return token; }
        /** 设置访问 token。 */
        public void setToken(String token) { this.token = token; }
        /** 返回 webhook token。 */
        public String getWebhookToken() { return webhookToken; }
        /** 设置 webhook token。 */
        public void setWebhookToken(String webhookToken) { this.webhookToken = webhookToken; }
        /** 返回 API 基址。 */
        public String getApiBase() { return apiBase; }
        /** 设置 API 基址。 */
        public void setApiBase(String apiBase) { this.apiBase = apiBase; }
    }

    /**
     * 微信（iLink）渠道配置（同构于 GitHub / 企业微信 / 飞书 / 钉钉 / GitLab）。
     *
     * <p>经 ChannelManager 接入 AgentScope-Java 原生 WeixinChannel（iLink 长轮询机器人，无 HTTP 入站端点，
     * 故 SecurityConfig 无需放行任何 /api/channels/weixin/* 路径），收敛到统一 HarnessGateway。
     * 凭据为 iLink {@code botToken}（固定凭据，经 {@code WeixinCredentialProvider.fixed} 注入，非扫码登录），
     * 由 yunxi 经环境变量注入，不进仓库。状态持久化由 {@code WeixinStateStore} 负责：默认 {@code inmemory}
     * （进程内、重启丢状态），设 {@code state-store=redis} 启用 yunxi 自实现 {@code RedisWeixinStateStore}
     * （复用平台全局 RedisConnectionFactory，重启可恢复 cursor / lease / inbox / context token）。</p>
     *
     * <p>配置键与 AgentScope-Java {@code WeixinChannelProperties.from(channelId, Map)} 对齐：
     * {@code accountId} / {@code baseUrl} / {@code ilinkUserId}（botToken 走凭据注入、不进 properties Map）；
     * {@code baseUrl} 默认 {@code https://ilinkai.weixin.qq.com}。长轮询各超时采用框架默认值，本配置不暴露。</p>
     */
    public static class Weixin {
        /** 是否启用微信（iLink）渠道；默认关闭。 */
        private boolean enabled = false;
        /** 渠道 ID，默认 weixin。 */
        private String channelId = "weixin";
        /** iLink 账号 ID，默认 weixin。 */
        private String accountId = "weixin";
        /** iLink 固定 botToken（环境变量注入，走凭据提供器不进 properties Map）。 */
        private String botToken;
        /** iLink 服务基址，默认 https://ilinkai.weixin.qq.com。 */
        private String baseUrl = "https://ilinkai.weixin.qq.com";
        /** iLink 用户 ID。 */
        private String ilinkUserId;
        /** 状态存储实现：inmemory（默认，进程内）或 redis（跨实例共享、重启可恢复）。 */
        private String stateStore = "inmemory";

        /** 是否启用微信渠道。 */
        public boolean isEnabled() { return enabled; }
        /** 设置启用状态。 */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        /** 返回渠道 ID。 */
        public String getChannelId() { return channelId; }
        /** 设置渠道 ID。 */
        public void setChannelId(String channelId) { this.channelId = channelId; }
        /** 返回 iLink 账号 ID。 */
        public String getAccountId() { return accountId; }
        /** 设置 iLink 账号 ID。 */
        public void setAccountId(String accountId) { this.accountId = accountId; }
        /** 返回 botToken。 */
        public String getBotToken() { return botToken; }
        /** 设置 botToken。 */
        public void setBotToken(String botToken) { this.botToken = botToken; }
        /** 返回 iLink 服务基址。 */
        public String getBaseUrl() { return baseUrl; }
        /** 设置 iLink 服务基址。 */
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        /** 返回 iLink 用户 ID。 */
        public String getIlinkUserId() { return ilinkUserId; }
        /** 设置 iLink 用户 ID。 */
        public void setIlinkUserId(String ilinkUserId) { this.ilinkUserId = ilinkUserId; }
        /** 返回状态存储实现名。 */
        public String getStateStore() { return stateStore; }
        /** 设置状态存储实现名。 */
        public void setStateStore(String stateStore) { this.stateStore = stateStore; }
    }

    /**
     * 渠道身份归一治理配置。
     *
     * <p>{@code channelTenants}：渠道 → 归属租户映射，仅映射内的渠道受治理（绑定关系为
     * 租户 + 渠道 + 渠道原始用户键 → 平台统一身份，经管理面写入配置平面）。映射为空（默认）
     * 时所有渠道全部透传，行为与未接入归一前完全一致。chatui 为编程式渠道（内部代码 /
     * 集成测试按原类型句柄驱动），即使误配进映射也不包装。</p>
     *
     * <p>{@code mode}：未绑定渠道用户的处置——{@code strict}（默认）按 fail-closed 拒绝该条
     * 入站消息并发审计事件；{@code fallback} 按原渠道身份透传并告警（仅限开发 / 单机联调环境）。</p>
     */
    public static class Identity {
        /** 未绑定身份处置模式：strict（默认，fail-closed 拒绝）或 fallback（透传并告警）。 */
        private String mode = "strict";
        /** 受治理渠道到归属租户映射：key=channelId，value=tenantId；空映射=全部透传。 */
        private Map<String, String> channelTenants = new java.util.LinkedHashMap<>();

        /** 返回未绑定处置模式。 */
        public String getMode() { return mode; }
        /** 设置未绑定处置模式。 */
        public void setMode(String mode) { this.mode = mode; }
        /** 返回渠道→租户映射（key=channelId，value=tenantId）。 */
        public Map<String, String> getChannelTenants() { return channelTenants; }
        /** 设置渠道→租户映射。 */
        public void setChannelTenants(Map<String, String> channelTenants) { this.channelTenants = channelTenants; }
    }
}
