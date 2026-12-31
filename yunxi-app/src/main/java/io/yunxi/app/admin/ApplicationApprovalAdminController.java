package io.yunxi.app.admin;

import io.yunxi.app.admin.ApplicationOnboardingService.ApproveRequest;
import io.yunxi.app.admin.ApplicationOnboardingService.ApproveResult;
import io.yunxi.app.admin.ApplicationOnboardingService.OnboardingException;
import io.yunxi.app.admin.ApplicationOnboardingService.RejectRequest;
import io.yunxi.definition.ApplicationRegistrationRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：第三方应用自助接入申请单的审批、拒绝与领取令牌重签。
 *
 * <p>仅平台管理员可达；审批时决定租户归属，领取令牌明文仅审批或重签响应首返一次。</p>
 */
@RestController
@RequestMapping("/v1/admin/application-requests")
public class ApplicationApprovalAdminController {

    /** 自助接入服务。 */
    private final ApplicationOnboardingService service;

    /** 注入自助接入服务。 */
    public ApplicationApprovalAdminController(ApplicationOnboardingService service) {
        this.service = service;
    }

    /** 列示全部申请单供管理端审批。 */
    @GetMapping
    public List<ApplicationRegistrationRequest> list() {
        return service.listRequests();
    }

    /** 批准申请：指定已有租户或一并新建租户，返回一次性领取令牌明文。 */
    @PostMapping("/{requestId}/approve")
    public ResponseEntity<ApproveResult> approve(@PathVariable String requestId,
            @RequestBody ApproveRequest request) {
        return ResponseEntity.ok(service.approve(requestId, request));
    }

    /** 拒绝申请：终态并记录原因。 */
    @PostMapping("/{requestId}/reject")
    public ResponseEntity<ApplicationRegistrationRequest> reject(@PathVariable String requestId,
            @RequestBody(required = false) RejectRequest request) {
        return ResponseEntity.ok(service.reject(requestId, request));
    }

    /** 重签一次性领取令牌；仅未领证时可重签，旧令牌立即失效。 */
    @PostMapping("/{requestId}/reissue-claim")
    public ResponseEntity<Map<String, String>> reissue(@PathVariable String requestId) {
        return ResponseEntity.ok(Map.of("claimToken", service.reissueClaimToken(requestId)));
    }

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
