package io.yunxi.definition;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * {@link SpecCodec} 的 YAML 实现。使用 Jackson 的 YAML 工厂；AgentSpec 记录被原样序列化，
 * 因此磁盘形态与契约形态一致（两者不会出现漂移）。
 */
public class YamlSpecCodec implements SpecCodec {

    /** YAML 专用 ObjectMapper（严格拒绝未知字段，避免拼错的限制段静默失效）。 */
    private final ObjectMapper mapper = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, false)
            .build();

    /** 把 AgentSpec 序列化为 YAML 文本；失败包装为 {@link IllegalArgumentException}。 */
    @Override
    public String encode(AgentSpec spec) {
        try {
            return mapper.writeValueAsString(spec);
        } catch (Exception e) {
            throw new IllegalArgumentException("failed to encode AgentSpec", e);
        }
    }

    /** 把 YAML 文本反序列化为 AgentSpec；失败包装为 {@link IllegalArgumentException}。 */
    @Override
    public AgentSpec decode(String content) {
        try {
            return mapper.readValue(content, AgentSpec.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("failed to decode AgentSpec", e);
        }
    }

    /** 返回媒体类型 {@code application/x-yaml}。 */
    @Override
    public String mediaType() {
        return "application/x-yaml";
    }
}
