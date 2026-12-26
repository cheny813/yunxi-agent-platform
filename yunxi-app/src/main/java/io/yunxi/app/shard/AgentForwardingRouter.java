package io.yunxi.app.shard;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import io.yunxi.ingress.ShardForwarder;

/**
 * 跨实例转发路由器：四协议 ingress 入口对 non-owned {@code agentId} 经 HTTP 转发至 owner 实例
 * {@code baseUrl}（取自 Nacos 实例 {@code baseUrl} metadata，缺失推导 {@code http://{ip}:{port}}）；
 * owner == 本实例则本地处理。实现 {@link ShardForwarder} SPI（入口织面仅依赖该接口，避免模块环）。
 *
 * <p>fail-open：Nacos 不可达 / 实例列表空 / 无 owner 信息 / 转发异常 → 返回 {@code null}，
 * 由调用方本地兜底构建处理（不静默丢失请求、不 5xx）。</p>
 */
@Component
@ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
public class AgentForwardingRouter implements ShardForwarder {

    /** 分片归属解析器：判定 owner 与本实例归属。 */
    private final AgentShardResolver resolver;
    /** Nacos 命名服务：按 serviceName 查 owner 实例元数据。 */
    private final NamingService namingService;
    /** 本平台在 Nacos 注册的服务名。 */
    private final String serviceName;
    /** 转发 HTTP 客户端：执行一次性与流式转发。 */
    private final RestClient forwardingClient;

    /** 注入分片解析器、Nacos 服务、服务名与转发客户端构造路由器。 */
    public AgentForwardingRouter(AgentShardResolver resolver,
            NamingService namingService,
            @Value("${yunxi.shard.service-name:yunxi-runtime}") String serviceName,
            RestClient forwardingClient) {
        this.resolver = resolver;
        this.namingService = namingService;
        this.serviceName = serviceName;
        this.forwardingClient = forwardingClient;
    }

    /**
     * 若 {@code agentId} 非本实例拥有，转发至 owner {@code baseUrl} 并返回 owner 响应；否则返回 {@code null}
     * （调用方本地处理，含 fail-open 兜底）。
     */
    public ResponseEntity<String> forwardIfNeeded(String agentId, String path,
            HttpMethod method, String body, HttpHeaders headers) {
        if (resolver.owns(agentId)) {
            return null;
        }
        String ownerKey = resolver.resolveOwnerInstanceKey(agentId);
        if (ownerKey == null) {
            return null; // 无 owner 信息，fail-open 本地兜底
        }
        String baseUrl = resolveOwnerBaseUrl(ownerKey);
        if (baseUrl == null) {
            return null; // owner 不可达 / 未注册，fail-open 本地兜底
        }
        try {
            return prepare(baseUrl, path, method, body, headers)
                    .retrieve()
                    .toEntity(String.class);
        } catch (Exception e) {
            return null; // 转发异常，fail-open 本地兜底（不 5xx）
        }
    }

    /**
     * 流式（SSE）转发到给定 {@code OutputStream}：若 {@code agentId} 非本实例拥有，经 {@code forwardingClient} 抽取 owner 的
     * SSE 原始字节，逐块写入 {@code out}（raw 透传，不做 {@code data:} 二次封装，避免破坏 SSE 帧），返回 {@code true}；
     * 否则返回 {@code false}（调用方本地兜底）。转发过程中发生 I/O / 传输异常则抛出 RuntimeException（此时 {@code out}
     * 可能已部分写入，调用方不应再本地兜底）。
     *
     * <p>与 {@link #forwardIfNeeded} 同源：复用 {@code resolver} 分片真相、{@code resolveOwnerBaseUrl} owner 寻址、
     * {@code forwardingClient} 及其超时配置。{@code body} 经 {@link Supplier} 惰性获取，仅在实际转发时读取，
     * 避免 owned 路径提前消费请求体。</p>
     */
    public boolean forwardStreamTo(OutputStream out, String agentId, String path, HttpMethod method,
            Supplier<String> bodySupplier, HttpHeaders headers) {
        if (resolver.owns(agentId)) {
            return false;
        }
        String ownerKey = resolver.resolveOwnerInstanceKey(agentId);
        if (ownerKey == null) {
            return false; // 无 owner 信息，fail-open 本地兜底
        }
        String baseUrl = resolveOwnerBaseUrl(ownerKey);
        if (baseUrl == null) {
            return false; // owner 不可达 / 未注册，fail-open 本地兜底
        }
        String body = bodySupplier.get();
        prepare(baseUrl, path, method, body, headers)
                .exchange((request, response) -> {
                    try (InputStream in = response.getBody()) {
                        pumpResponseToStream(in, out);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    return null;
                });
        return true;
    }

    /** 构建转发请求：透传入站头，仅在请求体非空时设置 body，避免 null 触发 NPE 或空串补默认 Content-Type。 */
    private RestClient.RequestBodySpec prepare(String baseUrl, String path, HttpMethod method,
            String body, HttpHeaders headers) {
        RestClient.RequestBodySpec spec = forwardingClient.method(method)
                .uri(baseUrl + path)
                .headers(h -> copyRequestHeaders(headers, h));
        if (body != null && !body.isEmpty()) {
            spec.body(body);
        }
        return spec;
    }

    /** 以 8KB 缓冲把 owner 响应流原样泵送到目标输出流并 flush。 */
    private void pumpResponseToStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        out.flush();
    }

    /** 透传入站头到转发请求，跳过由客户端重算的 content-length / transfer-encoding。 */
    private void copyRequestHeaders(HttpHeaders source, HttpHeaders target) {
        if (source == null) {
            return;
        }
        source.forEach((name, values) -> {
            if ("content-length".equalsIgnoreCase(name) || "transfer-encoding".equalsIgnoreCase(name)) {
                return; // 跳过重算的 hop-by-hop 头
            }
            for (String value : values) {
                target.add(name, value);
            }
        });
    }

    /** 按 owner 实例 ID 从 Nacos 查 baseUrl metadata，缺失推导 http://{ip}:{port}；不可达返回 null。 */
    private String resolveOwnerBaseUrl(String ownerKey) {
        try {
            List<Instance> instances = namingService.getAllInstances(serviceName);
            if (instances == null) {
                return null;
            }
            for (Instance inst : instances) {
                if (ownerKey.equals(inst.getInstanceId())) {
                    Map<String, String> metadata = inst.getMetadata();
                    if (metadata != null) {
                        String baseUrl = metadata.get("baseUrl");
                        if (baseUrl != null && !baseUrl.isBlank()) {
                            return baseUrl;
                        }
                        // 缺失 baseUrl：推导 http://{ip}:{port}
                        if (inst.getIp() != null) {
                            return "http://" + inst.getIp() + ":" + inst.getPort();
                        }
                    }
                    return null;
                }
            }
            return null; // 未找到 owner 实例，fail-open 本地兜底
        } catch (NacosException e) {
            return null; // Nacos 不可达，fail-open 本地兜底
        }
    }
}
