package io.yunxi.app.admin;

import io.yunxi.app.admin.ModelCatalogAdminService.CatalogView;
import io.yunxi.app.admin.ModelCatalogAdminService.ProbeResult;
import io.yunxi.definition.ModelCatalogEntry;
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
 * 模型目录管理端（管理员操作，{@code /v1/admin/**} 统一认证兜底）：
 * 目录 CRUD + 连通性测试端点。读取路径一律掩码回显，明文只在写入请求中出现一次。
 */
@RestController
@RequestMapping("/v1/admin/model-catalog")
public class ModelCatalogAdminController {

    /** 目录保存请求体（创建与覆盖同形，同逻辑名最新胜出）。 */
    public record UpsertRequest(
            String logicalName, String provider, String modelName, String baseUrl,
            String baseUrlEnv, String apiKey, String apiKeyEnv, String type, String costTier,
            int contextWindow) {
    }

    /** 连通性测试请求体：候选配置未入库，测试通过后由调用方另行保存。 */
    public record ProbeRequest(String modelName, String baseUrl, String apiKey, String provider) {
    }

    /** 管理端服务：校验 / 写入 / 探针 / 审计的统一入口。 */
    private final ModelCatalogAdminService service;

    /** 注入管理端服务构造控制器。 */
    public ModelCatalogAdminController(ModelCatalogAdminService service) {
        this.service = service;
    }

    /** 创建或覆盖一条目录条目（保存期校验，坏配置 400 不入库）。 */
    @PostMapping
    public ModelCatalogEntry save(@RequestBody UpsertRequest request) {
        return service.save(new ModelCatalogEntry(
                request.logicalName(), request.provider(), request.modelName(),
                request.baseUrl(), request.baseUrlEnv(), request.apiKey(), request.apiKeyEnv(),
                request.type(), request.costTier(), request.contextWindow()), operator());
    }

    /** 全部目录条目（掩码回显，响应不含明文 key）。 */
    @GetMapping
    public List<CatalogView> list() {
        return service.list();
    }

    /** 连通性测试：对候选端点真实最小调用（流式一步），结果不含明文。 */
    @PostMapping("/test")
    public ProbeResult test(@RequestBody ProbeRequest request) {
        return service.testConnectivity(
                request.modelName(), request.baseUrl(), request.apiKey(), request.provider());
    }

    /** 删除目录条目；被租户绑定引用时 400 并列出引用租户（拒绝而非级联摘除绑定）。 */
    @DeleteMapping("/{logicalName}")
    public ResponseEntity<Map<String, String>> delete(@PathVariable String logicalName) {
        service.delete(logicalName, operator());
        return ResponseEntity.ok(Map.of("deleted", logicalName));
    }

    /** 服务层拒绝（校验失败 / 删除保护 / 绑定目标不存在）统一映射 400，带原始拒绝理由。 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleRejected(IllegalArgumentException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("error", "invalid_request", "message", e.getMessage()));
    }

    /** 操作者取安全上下文主体（管理端统一认证兜底）。 */
    private static String operator() {
        try {
            var auth = org.springframework.security.core.context.SecurityContextHolder
                    .getContext().getAuthentication();
            if (auth != null && auth.getName() != null && !auth.getName().isBlank()) {
                return auth.getName();
            }
        } catch (RuntimeException ignored) {
            // 无安全上下文（纯单测直调）时由服务层兜底 unknown。
        }
        return "unknown";
    }
}
