package io.yunxi.runtime;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.CustomAgentVersion;
import io.yunxi.definition.YamlSpecCodec;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 自定义 Agent 目录：自由编辑定义的保存、发布、版本固化与回滚。
 *
 * <p>发布门禁复用 {@link AgentSpecPublishGate}，不复制安全不变量。
 * 已发布定义由 {@code AgentDefinitionLoader} 按 PUBLISHED 状态投影到运行时，不写入 agent_spec 类别，
 * 避免同一 agentId 出现两份真相。
 */
public class CustomAgentCatalog {

    /** 配置中心：自定义 Agent head 与版本历史的唯一真相源。 */
    private final ConfigCenter configCenter;
    /** 共享安全门禁。 */
    private final AgentSpecPublishGate securityGate;
    /** YAML 编解码器。 */
    private final YamlSpecCodec codec = new YamlSpecCodec();

    public CustomAgentCatalog(ConfigCenter configCenter, AgentSpecPublishGate securityGate) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.securityGate = Objects.requireNonNull(securityGate, "securityGate");
    }

    /** IDE 式编辑请求：完整 AgentSpec YAML，身份 id 由服务端按命名空间强制改写。 */
    public record SaveRequest(String tenantId, String localName, String yaml, String operator) {}

    /** 保存草稿；同名重存保留创建痕迹与上次发布版本，状态回到 DRAFT。 */
    public CustomAgentDefinition save(SaveRequest request) {
        Objects.requireNonNull(request, "request");
        if (isBlank(request.tenantId()) || isBlank(request.localName())
                || isBlank(request.yaml()) || isBlank(request.operator())) {
            throw new IllegalArgumentException("tenantId/localName/yaml/operator 均不得为空白");
        }
        String agentId = CustomAgentDefinition.customAgentId(request.tenantId(), request.localName());
        AgentSpec parsed = codec.decode(request.yaml());
        AgentSpec spec = withIdentity(parsed, agentId, request.localName());
        securityGate.validatePublishableSpec(spec, "自定义 Agent 保存");

        Optional<CustomAgentDefinition> prior = configCenter.findCustomAgent(agentId);
        String now = Instant.now().toString();
        CustomAgentDefinition draft = new CustomAgentDefinition(
                agentId,
                spec,
                CustomAgentDefinition.Status.DRAFT,
                request.tenantId(),
                prior.map(CustomAgentDefinition::version).orElse(0),
                prior.map(CustomAgentDefinition::createdBy).orElse(request.operator()),
                prior.map(CustomAgentDefinition::createdAt).orElse(now),
                now,
                request.yaml());
        configCenter.registerCustomAgent(draft);
        return draft;
    }

    /** 发布草稿：重跑共享门禁、追加不可变版本行、head 状态置 PUBLISHED。 */
    public CustomAgentDefinition publish(String agentId, String operator, String note) {
        CustomAgentDefinition head = require(agentId);
        if (head.status() != CustomAgentDefinition.Status.DRAFT) {
            throw new IllegalArgumentException("仅 DRAFT 状态可发布，当前状态: " + head.status());
        }
        securityGate.validatePublishableSpec(head.spec(), "自定义 Agent 发布门禁");
        int version = head.version() + 1;
        String now = Instant.now().toString();
        configCenter.registerCustomAgentVersion(new CustomAgentVersion(
                agentId, version, head.spec(), CustomAgentDefinition.Status.PUBLISHED,
                operator, now, note, head.rawYaml()));
        CustomAgentDefinition published = new CustomAgentDefinition(
                agentId, head.spec(), CustomAgentDefinition.Status.PUBLISHED, head.tenantId(),
                version, head.createdBy(), head.createdAt(), now, head.rawYaml());
        configCenter.registerCustomAgent(published);
        return published;
    }

    /** 回滚：历史版本重新通过门禁后回写 head，不追加新版本行。 */
    public CustomAgentDefinition rollback(String agentId, int version, String operator, String reason) {
        require(agentId);
        CustomAgentVersion target = listVersions(agentId).stream()
                .filter(item -> item.version() == version)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("回滚目标版本不存在: " + agentId + " v" + version));
        securityGate.validatePublishableSpec(target.spec(), "自定义 Agent 回滚门禁");
        CustomAgentDefinition restored = new CustomAgentDefinition(
                agentId, target.spec(), CustomAgentDefinition.Status.PUBLISHED,
                CustomAgentDefinition.tenantIdOf(agentId), version, operator,
                require(agentId).createdAt(), Instant.now().toString(), target.rawYaml());
        configCenter.registerCustomAgent(restored);
        return restored;
    }

    /** 列出指定租户的自定义 Agent head。 */
    public List<CustomAgentDefinition> list(String tenantId) {
        return configCenter.listCustomAgents(tenantId);
    }

    /** 按 agentId 读取全部版本（升序）。 */
    public List<CustomAgentVersion> listVersions(String agentId) {
        return configCenter.listCustomAgentVersions(agentId);
    }

    /** 移除 head 与全部版本历史。 */
    public void remove(String agentId) {
        require(agentId);
        configCenter.removeCustomAgent(agentId);
    }

    private CustomAgentDefinition require(String agentId) {
        return configCenter.findCustomAgent(agentId)
                .orElseThrow(() -> new IllegalArgumentException("自定义 Agent 不存在: " + agentId));
    }

    /** 强制服务端命名空间身份，避免编辑者自带 agentId 绕过隔离。 */
    private static AgentSpec withIdentity(AgentSpec parsed, String agentId, String localName) {
        AgentSpec.Identity identity = parsed.identity();
        String name = identity == null || isBlank(identity.name()) ? localName : identity.name();
        String description = identity == null || identity.description() == null ? "" : identity.description();
        return new AgentSpec(
                new AgentSpec.Identity(agentId, name, description),
                parsed.skill(), parsed.mcp(), parsed.state(), parsed.permission(),
                parsed.toolkit(), parsed.subagents(), parsed.sandbox(), parsed.schedule(),
                parsed.plan(), parsed.intent(), parsed.a2ui(), parsed.generate());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
