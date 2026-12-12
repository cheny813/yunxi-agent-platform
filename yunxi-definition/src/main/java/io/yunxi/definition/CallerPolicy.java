package io.yunxi.definition;

import java.util.List;

/**
 * 调用者策略：某租户某调用者范围（scope）下可使用工具的 allow / deny / ask 三清单。
 *
 * <p>真相源为配置平面（kind=caller_policy，item_id=tenantId:scope），运行时镜像读；
 * 判定语义 = 定义门（构建期 PermissionTemplateResolver，翻译进框架 {@code PermissionContextState}
 * 由框架 {@code PermissionEngine} 裁决）AND 调用者门（本策略，运行期由框架 Toolkit 层的
 * {@code CallerPolicyInterceptor} 做参数级 allow/deny 判定）。两道门分处框架权限引擎与产品平面拦截器，
 * 共享数据模型与判定顺序；调用者门不建第二套权限引擎。</p>
 *
 * <p>scope 取值约定：{@code user:&lt;userId&gt;} / {@code app:&lt;appId&gt;} / {@code default}。
 * 运行时按 user → app → default 顺序取首个命中的策略；未命中 = 该调用者无调用者门（透传，
 * 定义门照常）。ask 清单不拦截，交由框架定义门 / HITL 确认流程处置。</p>
 *
 * @param tenantId  租户 id
 * @param scope     调用者范围（user:&lt;id&gt; / app:&lt;id&gt; / default）
 * @param allow     白名单：非空时，调用者只能使用清单内（且参数规则匹配）的工具
 * @param deny      黑名单：命中（含参数规则匹配）即拒绝该次调用
 * @param ask       需确认清单：本中间件不拦截，交由框架定义门 / HITL 处置
 * @param updatedAt 最后更新时间（ISO-8601）
 */
public record CallerPolicy(
        String tenantId,
        String scope,
        List<CallerPolicyRule> allow,
        List<CallerPolicyRule> deny,
        List<CallerPolicyRule> ask,
        String updatedAt) {

    /** 空值归一化：字符串置空串，三清单置不可变空列表，避免下游空指针。 */
    public CallerPolicy {
        tenantId = tenantId == null ? "" : tenantId.trim();
        scope = scope == null ? "" : scope.trim();
        allow = allow == null ? List.of() : List.copyOf(allow);
        deny = deny == null ? List.of() : List.copyOf(deny);
        ask = ask == null ? List.of() : List.copyOf(ask);
        updatedAt = updatedAt == null ? "" : updatedAt;
    }

    /** 配置平面 item_id：tenantId:scope。 */
    public String itemId() {
        return tenantId + ":" + scope;
    }
}
