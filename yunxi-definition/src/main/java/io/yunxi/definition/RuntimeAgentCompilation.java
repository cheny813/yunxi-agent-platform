package io.yunxi.definition;

import java.util.List;
import java.util.Objects;

/**
 * 定义平面。在线 Agent 的能力编译元数据：记录编译输入与结果，供发布/回滚重编译核验。
 *
 * <p>片段本体不在定义中复制，只保存配置中心的版本引用；编译结果是纯函数产物，
 * 发布与回滚按同一元数据重算哈希，防止 head 或历史快照被绕过门禁改写。</p>
 */
public record RuntimeAgentCompilation(
        /** 编译来源的发布包模板 agentId。 */
        String templateAgentId,
        /** 已审核能力片段引用（租户内寻址）。 */
        List<CapabilityFragmentRef> fragmentRefs,
        /** 编译前请求的技能白名单裁剪；null 表示不裁剪。 */
        List<String> skillWhitelist,
        /** 编译产物的确定性哈希（SHA-256 十六进制）。 */
        String capabilityHash,
        /** 相对模板的能力变化明细，按能力类型稳定排序。 */
        List<String> capabilityDiff) {

    /** 校验必填字段并固定引用与差异为不可变快照。 */
    public RuntimeAgentCompilation {
        Objects.requireNonNull(templateAgentId, "templateAgentId");
        Objects.requireNonNull(capabilityHash, "capabilityHash");
        if (templateAgentId.isBlank()) {
            throw new IllegalArgumentException("templateAgentId 不得为空");
        }
        fragmentRefs = fragmentRefs == null ? List.of() : List.copyOf(fragmentRefs);
        capabilityDiff = capabilityDiff == null ? List.of() : List.copyOf(capabilityDiff);
    }
}
