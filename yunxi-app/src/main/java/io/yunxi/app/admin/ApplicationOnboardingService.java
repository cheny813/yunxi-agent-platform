package io.yunxi.app.admin;

import io.yunxi.app.admin.ApplicationCredentialAdminController.RotationKeyFactory;
import io.yunxi.config.ApplicationOnboardingStore;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationClaimToken;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationRegistrationRequest;
import io.yunxi.definition.ApplicationRegistrationStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 第三方应用自助接入的审批与发证服务。
 *
 * <p>申请单只承载候选 appId 与联系信息；管理员审批时确定租户并签发一次性领取令牌；
 * 应用系统在领取时才生成凭证并一次性取得明文 secret，平台全程不保存明文。</p>
 *
 * <p>申请单存储由唯一的 {@link ConfigCenter} 实现提供，不另建存储 Bean；未实现
 * {@link ApplicationOnboardingStore} 的测试替身装配时不影响既有上下文，但调用本服务会失败。</p>
 */
@Service
public final class ApplicationOnboardingService {

    /** 候选 appId 格式约束：字母数字开头，允许点、下划线、连字符，长度 2~64。 */
    private static final Pattern APP_ID_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$");
    /** 租户标识格式约束。 */
    private static final Pattern TENANT_ID_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$");
    /** 领取令牌随机字节数。 */
    private static final int TOKEN_BYTES = 32;

    private final ApplicationOnboardingStore store;
    private final ConfigCenter configCenter;
    private final TenantLifecycleService lifecycle;
    private final RotationKeyFactory keyFactory;
    private final AdminAuditSink auditSink;
    private final Duration claimTokenTtl;
    private final SecureRandom random = new SecureRandom();

    /** 注入唯一配置中心、租户生命周期服务、密钥工厂、审计出口与领取令牌有效期（分钟）。 */
    public ApplicationOnboardingService(ConfigCenter configCenter,
            TenantLifecycleService lifecycle, RotationKeyFactory keyFactory, AdminAuditSink auditSink,
            @Value("${yunxi.security.claim-token-ttl-minutes:10}") long claimTokenTtlMinutes) {
        this.store = configCenter instanceof ApplicationOnboardingStore onboardingStore
                ? onboardingStore : null;
        this.configCenter = configCenter;
        this.lifecycle = lifecycle;
        this.keyFactory = keyFactory;
        this.auditSink = auditSink;
        this.claimTokenTtl = Duration.ofMinutes(claimTokenTtlMinutes);
    }

    /** 返回共享申请单存储；配置中心实现未支持时拒绝服务。 */
    private ApplicationOnboardingStore requireStore() {
        if (store == null) {
            throw new IllegalStateException("当前 ConfigCenter 实现未接入自助接入申请单存储");
        }
        return store;
    }

    /** 自助提交申请：返回申请单号与 PENDING，不返回密钥也不接受租户指定。 */
    public SubmitResult submit(SubmitRequest request) {
        if (request == null || !validAppId(request.appId()) || blank(request.displayName())
                || blank(request.contact()) || blank(request.purpose())) {
            throw new OnboardingException(OnboardingException.Code.INVALID_REQUEST,
                    "appId、名称、联系人与用途不得为空且 appId 格式须合法");
        }
        if (request.displayName().length() > 128 || request.contact().length() > 256
                || request.purpose().length() > 1024) {
            throw new OnboardingException(OnboardingException.Code.INVALID_REQUEST, "申请字段超出长度上限");
        }
        String appId = request.appId().trim();
        if (configCenter.getApplication(appId).isPresent() || requireStore().listRequests().stream()
                .anyMatch(r -> appId.equals(r.appId()) && r.status() != ApplicationRegistrationStatus.REJECTED)) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "该 appId 已注册或存在未决申请");
        }
        String requestId = "req-" + UUID.randomUUID();
        ApplicationRegistrationRequest pending = ApplicationRegistrationRequest.pending(
                requestId, appId, request.displayName().trim(), request.contact().trim(), request.purpose().trim());
        if (!requireStore().insertRequestIfAbsent(pending)) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "申请单已存在");
        }
        audit("onboarding.submit", requestId, appId, "SUCCESS", Map.of());
        return new SubmitResult(requestId, pending.status());
    }

    /** 管理员审批：确定已有租户或新建租户，写 ACTIVE 应用注册并签发一次性领取令牌。 */
    public ApproveResult approve(String requestId, ApproveRequest request) {
        ApplicationRegistrationRequest current = requireRequest(requestId);
        if (current.status() != ApplicationRegistrationStatus.PENDING) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "申请单已决策");
        }
        if (request == null || !validTenantId(request.tenantId())) {
            throw new OnboardingException(OnboardingException.Code.INVALID_REQUEST, "tenantId 格式不合法");
        }
        String tenantId = request.tenantId().trim();
        if (configCenter.getTenant(tenantId).isEmpty()) {
            if (blank(request.newTenantDisplayName())) {
                throw new OnboardingException(OnboardingException.Code.INVALID_REQUEST,
                        "租户未登记；新建租户须提供展示名");
            }
            lifecycle.register(Tenant.active(tenantId, request.newTenantDisplayName().trim()));
        }
        if (configCenter.getApplication(current.appId()).isPresent()) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "应用已注册");
        }
        ApplicationRegistrationRequest approved = current.withApproved(tenantId);
        if (!requireStore().compareAndSetRequestStatus(requestId, ApplicationRegistrationStatus.PENDING, approved)) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "申请单已被其他管理员决策");
        }
        configCenter.registerApplication(RegisteredApplication.active(current.appId(), tenantId,
                current.displayName(), Boolean.TRUE.equals(request.endUserAssertionEnabled())));
        String claimToken = issueClaimToken(requestId);
        audit("onboarding.approve", requestId, current.appId(), "SUCCESS", Map.of("tenantId", tenantId));
        return new ApproveResult(approved, claimToken);
    }

    /** 管理员拒绝：申请单进入终态，不创建应用注册或凭证。 */
    public ApplicationRegistrationRequest reject(String requestId, RejectRequest request) {
        ApplicationRegistrationRequest current = requireRequest(requestId);
        if (current.status() != ApplicationRegistrationStatus.PENDING) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "申请单已决策");
        }
        String reason = request == null || blank(request.reason()) ? "管理员拒绝" : request.reason().trim();
        ApplicationRegistrationRequest rejected = current.withRejected(reason);
        if (!requireStore().compareAndSetRequestStatus(requestId, ApplicationRegistrationStatus.PENDING, rejected)) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "申请单已被其他管理员决策");
        }
        audit("onboarding.reject", requestId, current.appId(), "SUCCESS", Map.of("reason", reason));
        return rejected;
    }

    /** 应用系统凭一次性领取令牌获取密钥；此刻才生成凭证并返回唯一一次明文。 */
    public ClaimResult claim(String requestId, String claimToken) {
        ApplicationRegistrationRequest request = requireRequest(requestId);
        if (request.status() != ApplicationRegistrationStatus.APPROVED) {
            throw new OnboardingException(OnboardingException.Code.UNAUTHORIZED, "申请单未获批准");
        }
        ApplicationClaimToken token = requireStore().getClaimToken(requestId).orElse(null);
        if (token == null || claimToken == null || !MessageDigest.isEqual(
                sha256(claimToken).getBytes(StandardCharsets.UTF_8),
                token.tokenHash().getBytes(StandardCharsets.UTF_8))) {
            throw new OnboardingException(OnboardingException.Code.UNAUTHORIZED, "领取令牌无效");
        }
        if (token.isExpired(Instant.now())) {
            throw new OnboardingException(OnboardingException.Code.UNAUTHORIZED, "领取令牌已过期");
        }
        if (token.consumed()) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "领取令牌已被消费");
        }
        if (!requireStore().consumeClaimToken(requestId, token.tokenHash())) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "领取令牌已被消费");
        }
        String keyId = keyFactory.newKeyId();
        String secret = keyFactory.newSecret();
        ApplicationCredential credential = ApplicationCredential.active(request.appId(), keyId,
                secret.substring(0, Math.min(8, secret.length())), sha256(secret));
        if (!configCenter.registerCredentialIfAbsent(credential)) {
            throw new IllegalStateException("凭证写入失败 appId=" + request.appId() + " keyId=" + keyId);
        }
        audit("onboarding.claim", requestId, request.appId(), "SUCCESS", Map.of("keyId", keyId));
        return new ClaimResult(request.appId(), keyId, secret);
    }

    /** 管理员重签一次性领取令牌；仅未领证时可重签，旧令牌立即失效。 */
    public String reissueClaimToken(String requestId) {
        ApplicationRegistrationRequest request = requireRequest(requestId);
        if (request.status() != ApplicationRegistrationStatus.APPROVED) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "仅已批准申请单可重签领取令牌");
        }
        ApplicationClaimToken existing = requireStore().getClaimToken(requestId).orElse(null);
        if (existing == null || existing.consumed()) {
            throw new OnboardingException(OnboardingException.Code.CONFLICT, "凭证已领取，不可重签令牌");
        }
        String reissued = issueClaimToken(requestId);
        audit("onboarding.reissue_claim", requestId, request.appId(), "SUCCESS", Map.of());
        return reissued;
    }

    /** 列示全部申请单供管理端审批。 */
    public java.util.List<ApplicationRegistrationRequest> listRequests() {
        return requireStore().listRequests();
    }

    /** 签发并保存令牌 hash，返回明文一次。 */
    private String issueClaimToken(String requestId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String plaintext = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String expiresAt = Instant.now().plus(claimTokenTtl).toString();
        requireStore().saveClaimToken(ApplicationClaimToken.issued(requestId, sha256(plaintext), expiresAt));
        return plaintext;
    }

    /** 读取申请单，不存在返回 404 语义异常。 */
    private ApplicationRegistrationRequest requireRequest(String requestId) {
        return requireStore().getRequest(requestId).orElseThrow(() ->
                new OnboardingException(OnboardingException.Code.NOT_FOUND, "申请单不存在"));
    }

    /** 写管理审计；payload 只记录非敏感标识，绝不包含 secret 或领取令牌明文。 */
    private void audit(String action, String requestId, String appId, String outcome,
            Map<String, Object> extra) {
        Map<String, Object> payload = new java.util.HashMap<>(extra);
        payload.put("appId", appId);
        auditSink.emit(new AdminAuditEvent(Instant.now(), operator(), "", action, requestId, outcome, payload));
    }

    /** 取当前管理操作主体，无安全上下文时回退 admin。 */
    private static String operator() {
        try {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext()
                    .getAuthentication();
            if (auth != null && auth.getName() != null && !auth.getName().isBlank()) {
                return auth.getName();
            }
        } catch (RuntimeException ignored) {
            // 纯单元测试无安全上下文时保留默认主体。
        }
        return "admin";
    }

    /** 对明文做 SHA-256 并 Base64 编码。 */
    private static String sha256(String value) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 校验 appId 格式。 */
    private static boolean validAppId(String value) {
        return value != null && APP_ID_PATTERN.matcher(value.trim()).matches();
    }

    /** 校验 tenantId 格式。 */
    private static boolean validTenantId(String value) {
        return value != null && TENANT_ID_PATTERN.matcher(value.trim()).matches();
    }

    /** 判断是否空白。 */
    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** 自助提交申请请求。 */
    @io.swagger.v3.oas.annotations.media.Schema(description = "第三方应用自助接入申请")
    public record SubmitRequest(
            @io.swagger.v3.oas.annotations.media.Schema(description = "候选应用标识，2~64 位字母数字及点/下划线/连字符", required = true)
            String appId,
            @io.swagger.v3.oas.annotations.media.Schema(description = "应用展示名", required = true)
            String displayName,
            @io.swagger.v3.oas.annotations.media.Schema(description = "联系人信息", required = true)
            String contact,
            @io.swagger.v3.oas.annotations.media.Schema(description = "接入用途说明", required = true)
            String purpose) {}

    /** 自助提交申请结果。 */
    public record SubmitResult(String requestId, ApplicationRegistrationStatus status) {}

    /** 管理员审批请求：tenantId 必填；租户不存在时须提供 newTenantDisplayName。 */
    public record ApproveRequest(String tenantId, String newTenantDisplayName,
                                 Boolean endUserAssertionEnabled) {}

    /** 管理员审批结果：返回一次性领取令牌明文。 */
    public record ApproveResult(ApplicationRegistrationRequest request, String claimToken) {}

    /** 管理员拒绝请求。 */
    public record RejectRequest(String reason) {}

    /** 应用系统领取结果：明文 secret 仅此一次返回。 */
    public record ClaimResult(String appId, String keyId, String secret) {}

    /** 业务异常与 HTTP 语义映射码。 */
    public static final class OnboardingException extends RuntimeException {
        /** 错误分类。 */
        public enum Code { INVALID_REQUEST, NOT_FOUND, CONFLICT, UNAUTHORIZED }

        private final Code code;

        /** 构造带分类与说明的业务异常。 */
        public OnboardingException(Code code, String message) {
            super(message);
            this.code = code;
        }

        /** 返回错误分类。 */
        public Code code() {
            return code;
        }
    }
}
