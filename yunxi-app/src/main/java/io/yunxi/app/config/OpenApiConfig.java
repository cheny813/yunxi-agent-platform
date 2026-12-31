package io.yunxi.app.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.media.Schema;
import java.util.ArrayList;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 第三方应用接口文档自动生成配置。
 *
 * <p>以 Controller 与 DTO 源码为唯一真相源，仅暴露第三方应用可调用端点；管理面与 MCP 管理写操作不进入该分组。
 * 文档端点由 {@code API_DOCS_ENABLED} 控制（默认开启），Swagger UI 由 {@code SWAGGER_UI_ENABLED} 控制。</p>
 */
@Configuration
@ConditionalOnProperty(name = "API_DOCS_ENABLED", havingValue = "true", matchIfMissing = true)
public class OpenApiConfig {

    /** 第三方应用接口分组元信息：声明认证方式与自助接入流程。 */
    @Bean
    public OpenAPI thirdPartyOpenApi() {
        return new OpenAPI().info(new Info()
                .title("云曦第三方应用接口")
                .version("2.1.0")
                .description("面向第三方应用的数据面接口。\n\n"
                        + "认证方式：\n"
                        + "1. 自助接入：POST /v1/public/application-requests 提交申请，管理员审批后凭一次性 claimToken "
                        + "调用 POST /v1/public/application-requests/{requestId}/claim 领取 appId/keyId/secret；\n"
                        + "2. 应用凭证三头：X-Yunxi-App-Id、X-Yunxi-Key-Id、X-Yunxi-Secret，仅可访问数据面；\n"
                        + "3. Bearer JWT：与凭证三头二选一，优先按 JWT 验签；\n"
                        + "4. 终端用户断言：开启能力的应用由 BFF 签发 X-Yunxi-End-User。\n"
                        + "管理面 /v1/admin/** 不在本分组内，凭证调用管理面返回 403。"));
    }

    /** 第三方分组：覆盖全部第三方可调用路径，并统一注入认证头说明。 */
    @Bean
    public GroupedOpenApi thirdPartyApi() {
        return GroupedOpenApi.builder()
                .group("third-party")
                .displayName("第三方应用接口")
                .pathsToMatch(
                        "/v1/public/**",
                        "/api/conversations",
                        "/api/conversations/stream",
                        "/v1/chat/completions",
                        "/a2a/**",
                        "/agui/**",
                        "/api/mcp/servers")
                .addOpenApiCustomizer(this::customizeThirdPartyPaths)
                .build();
    }

    /** 只保留第三方可见操作，并为非自助申请端点统一注入认证头参数。 */
    private void customizeThirdPartyPaths(OpenAPI openApi) {
        Paths paths = openApi.getPaths();
        if (paths == null) {
            return;
        }
        // 防御性收敛：任何管理面路径都不允许出现在第三方分组。
        paths.keySet().removeIf(path -> path.startsWith("/v1/admin/"));
        PathItem mcp = paths.get("/api/mcp/servers");
        if (mcp != null) {
            mcp.setPost(null);
            mcp.setPut(null);
            mcp.setDelete(null);
            if (mcp.readOperations().isEmpty()) {
                paths.remove("/api/mcp/servers");
            }
        }
        // 同一路径的同步/流式两个 @PostMapping 会被 springdoc 合并为一个操作，统一给出准确摘要。
        PathItem chat = paths.get("/v1/chat/completions");
        if (chat != null && chat.getPost() != null) {
            chat.getPost().setSummary("发起对话（OpenAI 兼容，同步 JSON 或 SSE 流式）");
            chat.getPost().setDescription("model 字段填 agentId；按请求参数选择同步 JSON 或 SSE 流式响应。");
        }
        paths.forEach((path, item) -> {
            boolean onboarding = path.startsWith("/v1/public/");
            item.readOperations().forEach(operation -> {
                if (operation.getSummary() == null || operation.getSummary().isBlank()) {
                    operation.setSummary(defaultSummary(path));
                }
                if (onboarding) {
                    addHeader(operation, "Content-Type", "请求体格式：application/json");
                } else {
                    addHeader(operation, "X-Yunxi-App-Id", "已注册第三方应用 ID，与 keyId/secret 配套使用");
                    addHeader(operation, "X-Yunxi-Key-Id", "应用凭证密钥 ID");
                    addHeader(operation, "X-Yunxi-Secret", "应用凭证明文密钥（仅存于调用方环境变量，不明文落库）");
                    addHeader(operation, "Authorization", "可选：Bearer JWT，与凭证三头二选一，Bearer 优先");
                }
            });
        });
    }

    /** 框架驱动的 AG-UI 端点无法在本仓加注解，由分组配置提供中文摘要兜底。 */
    private static String defaultSummary(String path) {
        if (path.startsWith("/agui/run")) {
            return "发送 AG-UI 运行请求（SSE 流式）";
        }
        return "第三方应用接口";
    }

    /** 向操作追加认证头参数（已存在同名参数时不重复添加）。 */
    private static void addHeader(Operation operation, String name, String description) {
        if (operation.getParameters() == null) {
            operation.setParameters(new ArrayList<>());
        }
        if (operation.getParameters().stream().anyMatch(p -> name.equals(p.getName()))) {
            return;
        }
        operation.addParametersItem(new Parameter()
                .in("header")
                .name(name)
                .description(description)
                .schema(new Schema<>().type("string")));
    }
}
