package io.yunxi.runtime.tenant;

import java.util.Map;
import java.util.Optional;

/**
 * 调用身份解析 SPI，可插拔。
 *
 * <p>从入站请求头解析 {@link CallIdentity}；验签失败或身份缺失返回 {@code Optional.empty()}，
 * 由上层（协议 Controller / Filter）按部署形态决定 401/403。<strong>这是身份解析的唯一抽象点</strong>——
 * {@link JwtIdentityResolver}（生产）与 {@link HeaderIdentityResolver}（本地开发）均实现本接口，
 * 业务代码只依赖接口，切换实现不改业务逻辑。</p>
 *
 * <p>与 {@link TenantResolver} 的分工：后者是只解析 tenantId 的纯函数，服务于内部路由 / forwarding 的
 * 租户键选择；本 SPI 解析"谁在调用"的完整身份（含 appId/userId），服务于身份鉴权。两者不重复——
 * {@link CallIdentity#tenantId()} 与 {@link TenantResolver} 的结果保持一致。</p>
 */
@FunctionalInterface
public interface TenantIdentityResolver {

    /** 解析调用身份；身份缺失或验签失败返回 {@code Optional.empty()}。 */
    Optional<CallIdentity> resolve(Map<String, String> headers);
}
