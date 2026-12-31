package io.yunxi.app.onboarding;

import io.yunxi.app.admin.ApplicationOnboardingService;
import io.yunxi.app.admin.ApplicationOnboardingService.ClaimResult;
import io.yunxi.app.admin.ApplicationOnboardingService.OnboardingException;
import io.yunxi.app.admin.ApplicationOnboardingService.SubmitRequest;
import io.yunxi.app.admin.ApplicationOnboardingService.SubmitResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据面开放入口：第三方应用自助提交接入申请与一次性领取凭证。
 *
 * <p>独立成包，不落入管理端数据权限切面作用域；只提供申请与领取，不含任何管理员能力。</p>
 */
@RestController
@RequestMapping("/v1/public/application-requests")
@Tag(name = "第三方应用自助接入", description = "第三方应用匿名提交接入申请、审批后凭一次性令牌领取凭证")
public class PublicApplicationOnboardingController {

    /** 自助接入服务。 */
    private final ApplicationOnboardingService service;

    /** 注入自助接入服务。 */
    public PublicApplicationOnboardingController(ApplicationOnboardingService service) {
        this.service = service;
    }

    /** 提交接入申请，返回申请单号与 PENDING；不返回密钥或租户信息。 */
    @Operation(summary = "提交第三方应用接入申请",
            description = "匿名提交候选 appId、展示名、联系人与用途；返回 requestId 与 PENDING，不返回密钥或租户。被拒后可用同一 appId 重新申请。")
    @PostMapping
    public ResponseEntity<SubmitResult> submit(@RequestBody SubmitRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.submit(request));
    }

    /** 凭一次性领取令牌获取应用凭证；明文 secret 仅此一次返回。 */
    @Operation(summary = "凭一次性令牌领取应用凭证",
            description = "管理员审批通过后，应用系统凭一次性 claimToken 领取 appId/keyId/secret；明文仅返回一次，须写入自身环境变量。")
    @PostMapping("/{requestId}/claim")
    public ResponseEntity<ClaimResult> claim(
            @Parameter(description = "申请单号", required = true) @PathVariable String requestId,
            @RequestBody ClaimRequest request) {
        String token = request == null ? null : request.claimToken();
        return ResponseEntity.ok(service.claim(requestId, token));
    }

    /** 领取请求体（令牌不进 URL）。 */
    @Schema(description = "一次性领取令牌请求体")
    public record ClaimRequest(
            @Schema(description = "管理员审批或重签时签发的一次性令牌，不进 URL", required = true)
            String claimToken) {}

    /** 业务异常按语义映射 HTTP 状态码。 */
    @ExceptionHandler(OnboardingException.class)
    public ResponseEntity<Map<String, String>> handle(OnboardingException e) {
        HttpStatus status = switch (e.code()) {
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
        };
        return ResponseEntity.status(status).body(Map.of("error", e.code().name(), "message", e.getMessage()));
    }
}
