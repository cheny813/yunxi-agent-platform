package io.yunxi.app.shard;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 本实例向 Nacos 注册（携带 {@code baseUrl} metadata，供跨实例转发寻址）。
 *
 * <p>实例身份经 {@link InstanceIdentity}（与 aistio fallback 同款的 {@code app-host-port}）。
 * {@code baseUrl} 优先取 {@code yunxi.aistio.base-url}，否则推导 {@code http://{host}:{port}}（与
 * {@link InstanceIdentity} 的 host 解析同源）。本实例在 Spring 上下文就绪后经 {@link #run(ApplicationArguments)}
 * 自动注册（此前 register() 无调用点，cluster 下 Nacos 服务永远为空、分片降级为单例环却不告警）；
 * 进程退出由 {@link #destroy()}（DisposableBean）触发优雅下线，使其他实例经订阅增量刷新哈希环。</p>
 */
@Component
@ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
public class ShardInstanceRegistrar implements ApplicationRunner, DisposableBean {

    /** 注册/注销告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ShardInstanceRegistrar.class);

    /** Nacos 命名服务：注册与注销本实例。 */
    private final NamingService namingService;
    /** 注册到的服务名。 */
    private final String serviceName;
    /** 本实例稳定身份键（app-host-port）。 */
    private final String instanceId;
    /** 对外可达 IP（配置优先，否则解析主机名）。 */
    private final String ip;
    /** 对外可达端口。 */
    private final int port;
    /** 对外 baseUrl（配置优先，否则推导 http://{ip}:{port}）。 */
    private final String baseUrl;

    /** 注入 Nacos 服务、实例身份与各项覆盖参数构造注册器。 */
    public ShardInstanceRegistrar(NamingService namingService,
                                  InstanceIdentity identity,
                                  @Value("${yunxi.shard.service-name:yunxi-runtime}") String serviceName,
                                  @Value("${yunxi.aistio.base-url:}") String configuredBaseUrl,
                                  @Value("${yunxi.shard.self-ip:}") String configuredIp,
                                  @Value("${yunxi.shard.self-port:${server.port:8080}}") int port) {
        this.namingService = namingService;
        this.serviceName = serviceName;
        this.instanceId = identity.instanceKey();
        String resolvedHost = (configuredIp != null && !configuredIp.isBlank())
                ? configuredIp : resolveHost();
        this.ip = resolvedHost;
        this.port = port;
        this.baseUrl = (configuredBaseUrl != null && !configuredBaseUrl.isBlank())
                ? configuredBaseUrl : "http://" + resolvedHost + ":" + port;
    }

    /**
     * Spring 上下文就绪后自动注册本实例，使分片环在启动期即拿到完整实例集。
     *
     * <p>Nacos 3.x 临时实例注册先把实例缓存进 redo 队列，断线时 SDK 自动重连并重做注册。
     * 因此首次注册失败不阻断启动——让 SDK 的自愈能力生效，本方法只记录告警。</p>
     */
    @Override
    public void run(ApplicationArguments args) {
        try {
            register();
        } catch (Exception e) {
            log.warn("Nacos 实例注册暂不可用，交由 SDK redo 自愈（service={} instance={}）：{}",
                    serviceName, instanceId, e.toString());
        }
    }

    /** 向 Nacos 注册本实例（携带 baseUrl metadata）。 */
    public void register() throws Exception {
        Instance inst = new Instance();
        inst.setServiceName(serviceName);
        inst.setInstanceId(instanceId);
        inst.setIp(ip);
        inst.setPort(port);
        Map<String, String> metadata = new HashMap<>();
        metadata.put("instanceId", instanceId);
        metadata.put("baseUrl", baseUrl);
        inst.setMetadata(metadata);
        namingService.registerInstance(serviceName, inst);
    }

    /**
     * 优雅下线：注销本实例，触发其他实例环增量刷新。
     *
     * <p>即使首次 register() 失败也要尝试注销：Nacos SDK 的 redo 队列可能已在断线重连后
     * 自动完成注册（此时 registered 仍为 false），不注销会在 TTL 窗口内留下指向死节点的脏实例。
     * 实例从未存在时 deregister 抛异常，此处吞掉即可。</p>
     */
    @Override
    public void destroy() {
        try {
            namingService.deregisterInstance(serviceName, ip, port);
        } catch (Exception e) {
            log.debug("Nacos 实例注销跳过（可能从未注册成功，service={} instance={}）：{}",
                    serviceName, instanceId, e.toString());
        }
    }

    /** 解析本机 IP/主机名：优先环境变量 HOSTNAME，否则取 InetAddress，失败回退 localhost。 */
    private String resolveHost() {
        String env = System.getenv("HOSTNAME");
        if (env != null && !env.isBlank()) {
            return env;
        }
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (java.net.UnknownHostException e) {
            return "localhost";
        }
    }
}
