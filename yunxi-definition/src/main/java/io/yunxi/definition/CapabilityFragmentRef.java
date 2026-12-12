package io.yunxi.definition;

import java.util.Objects;

/**
 * 定义平面。在线 Agent 引用的已审核能力片段版本。
 *
 * <p>定义只保存引用，不复制片段内容；片段本体仍由配置中心按版本不可变保存，避免两处真相。
 * 租户由宿主定义提供，引用本身只在租户内寻址。</p>
 */
public record CapabilityFragmentRef(
        /** 租户内稳定的片段标识。 */
        String fragmentId,
        /** 已审核的片段版本。 */
        int version) {

    /** 校验片段引用；版本号从 1 开始。 */
    public CapabilityFragmentRef {
        Objects.requireNonNull(fragmentId, "fragmentId");
        if (fragmentId.isBlank()) {
            throw new IllegalArgumentException("fragmentId 不得为空白");
        }
        if (version < 1) {
            throw new IllegalArgumentException("version 必须从 1 开始: " + version);
        }
    }

    /** 生成配置中心 itemId；租户由调用方提供。 */
    public String itemId(String tenantId) {
        return tenantId + ":" + fragmentId + ":v" + version;
    }
}
