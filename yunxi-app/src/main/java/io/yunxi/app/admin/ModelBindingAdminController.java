package io.yunxi.app.admin;

import io.yunxi.definition.ModelBinding;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 租户级模型绑定管理端（管理员操作，{@code /v1/admin/**} 统一认证兜底）：
 * 绑定 CRUD，绑定的目录条目必须存在（保存期校验）。
 */
@RestController
@RequestMapping("/v1/admin/model-bindings")
public class ModelBindingAdminController {

    /** 绑定保存请求体。 */
    public record BindingRequest(String tenantId, String modelLogicalName) {
    }

    /** 管理端服务：绑定校验 / 写入 / 审计的统一入口。 */
    private final ModelCatalogAdminService service;

    /** 注入管理端服务构造控制器。 */
    public ModelBindingAdminController(ModelCatalogAdminService service) {
        this.service = service;
    }

    /** 创建或覆盖租户绑定（同租户最新胜出；目标条目不存在 400）。 */
    @PostMapping
    public ModelBinding save(@RequestBody BindingRequest request) {
        return service.saveBinding(
                new ModelBinding(request.tenantId(), request.modelLogicalName()), operator());
    }

    /** 全部租户绑定。 */
    @GetMapping
    public List<ModelBinding> list() {
        return service.listBindings();
    }

    /** 摘除租户绑定（该租户回落平台静态路由）。 */
    @DeleteMapping("/{tenantId}")
    public ResponseEntity<Map<String, String>> delete(@PathVariable String tenantId) {
        service.deleteBinding(tenantId, operator());
        return ResponseEntity.ok(Map.of("deleted", tenantId));
    }

    /** 服务层拒绝统一映射 400。 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleRejected(IllegalArgumentException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("error", "invalid_request", "message", e.getMessage()));
    }

    /** 操作者取安全上下文主体。 */
    private static String operator() {
        try {
            var auth = org.springframework.security.core.context.SecurityContextHolder
                    .getContext().getAuthentication();
            if (auth != null && auth.getName() != null && !auth.getName().isBlank()) {
                return auth.getName();
            }
        } catch (RuntimeException ignored) {
            // 无安全上下文时由服务层兜底 unknown。
        }
        return "unknown";
    }
}
