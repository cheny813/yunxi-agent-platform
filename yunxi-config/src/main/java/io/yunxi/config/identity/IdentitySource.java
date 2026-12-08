package io.yunxi.config.identity;

import io.yunxi.definition.IdentityLink;
import java.util.List;

/**
 * 身份来源 SPI：向管理面批量供给渠道身份绑定（{@link IdentityLink}），供管理员批量导入
 * 共享真相源（{@code ConfigCenter}）。实现方可对接 IdP / 通讯录导出物；平台内建零依赖实现为
 * {@link StaticIdentitySource}（CSV 文件）。
 *
 * <p>实现约束：{@link #fetch()} 每次调用都须重新读取来源（来源内容可被运维更新后重导），
 * 返回的列表元素须已通过 {@link IdentityLink} 的必填校验（构造期完成）；来源不可达时抛
 * {@link IllegalStateException}，由导入端点转为失败响应，不做部分导入。</p>
 */
public interface IdentitySource {

    /** 来源逻辑名（导入端点按名选择来源，如 {@code static}）。 */
    String name();

    /** 读取当前全部身份绑定；每次调用重读来源，来源不可达即抛异常。 */
    List<IdentityLink> fetch();
}
