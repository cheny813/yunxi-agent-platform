package io.yunxi.capability;

import java.util.List;

/**
 * 能力层。模型目录中的单条模型定义（纯数据，由 {@code yunxi.models.catalog} 绑定）。
 *
 * <p>不携带任何框架 Provider 实现，只声明「逻辑名 → 框架模型 id」所需的元数据；
 * 框架模型 id 由 {@code provider + ":" + model} 拼接（例如 {@code dashscope:qwen3.8-27b}），
 * 经 {@link ModelFactory} 透传给 AgentScope-Java 的 {@code ModelRegistry} 解析。</p>
 */
public class ModelEntry {

    /** 框架 Provider 标识：dashscope / ollama 等，必须与 AgentScope-Java 已注册 Provider 的 providerId 一致。 */
    private String provider;

    /** 模型名，例如 qwen3.8-27b / bge-m3 / qwen2.5:7b（ollama 模型名可含冒号）。 */
    private String model;

    /**
     * 承载端点（base URL）的环境变量名，例如 OPENAI_BASE_URL；未声明时由框架 provider 走自身默认端点。
     * 与显式端点二选一（同一时刻只声明其中之一）。
     */
    private String baseUrlEnv;

    /** 承载 API Key 的环境变量名，例如 DASHSCOPE_API_KEY；本地模型（ollama）可空。 */
    private String apiKeyEnv;

    /** 用途分类：llm（对话大模型）/ decision（本地决策模型）/ embedding（本地矢量模型），缺省 llm。 */
    private String type = "llm";

    /**
     * 成本档（纯选型元数据，不参与框架 Model 构建）：cheap / standard / premium；缺省 standard。
     * 自动选型在「能力满足」前提下按成本档升序取最便宜的模型以省成本。
     */
    private String costTier = "standard";

    /** 能力强项（纯选型元数据）：reasoning / coding / vision(看图) / video(视频理解) / long-context / multilingual / fast 等。 */
    private List<String> strengths;

    /** 总上下文窗口 token（纯选型元数据）；空表示未知，不参与过滤。 */
    private Integer contextWindow;

    /** 延迟档（纯选型元数据）：low / medium / high；缺省空。 */
    private String latencyTier;

    /** 最大输出 token（纯选型元数据，可选）；缺省空。 */
    private Integer maxOutputTokens;

    /** 获取框架 Provider 标识。 */
    public String getProvider() {
        return provider;
    }

    /** 设置框架 Provider 标识（须与已注册 Provider 的 providerId 一致）。 */
    public void setProvider(String provider) {
        this.provider = provider;
    }

    /** 获取模型名。 */
    public String getModel() {
        return model;
    }

    /** 设置模型名。 */
    public void setModel(String model) {
        this.model = model;
    }

    /** 获取承载端点（base URL）的环境变量名。 */
    public String getBaseUrlEnv() {
        return baseUrlEnv;
    }

    /** 设置承载端点（base URL）的环境变量名（未声明时走框架 provider 默认端点）。 */
    public void setBaseUrlEnv(String baseUrlEnv) {
        this.baseUrlEnv = baseUrlEnv;
    }

    /** 获取承载 API Key 的环境变量名。 */
    public String getApiKeyEnv() {
        return apiKeyEnv;
    }

    /** 设置承载 API Key 的环境变量名（本地模型可为空）。 */
    public void setApiKeyEnv(String apiKeyEnv) {
        this.apiKeyEnv = apiKeyEnv;
    }

    /** 获取用途分类（llm / decision / embedding）。 */
    public String getType() {
        return type;
    }

    /** 设置用途分类。 */
    public void setType(String type) {
        this.type = type;
    }

    /** 获取成本档（cheap / standard / premium）。 */
    public String getCostTier() {
        return costTier;
    }

    /** 设置成本档。 */
    public void setCostTier(String costTier) {
        this.costTier = costTier;
    }

    /** 获取能力强项列表。 */
    public List<String> getStrengths() {
        return strengths;
    }

    /** 设置能力强项列表。 */
    public void setStrengths(List<String> strengths) {
        this.strengths = strengths;
    }

    /** 获取总上下文窗口 token 数（空表示未知）。 */
    public Integer getContextWindow() {
        return contextWindow;
    }

    /** 设置总上下文窗口 token 数。 */
    public void setContextWindow(Integer contextWindow) {
        this.contextWindow = contextWindow;
    }

    /** 获取延迟档（low / medium / high）。 */
    public String getLatencyTier() {
        return latencyTier;
    }

    /** 设置延迟档。 */
    public void setLatencyTier(String latencyTier) {
        this.latencyTier = latencyTier;
    }

    /** 获取最大输出 token 数。 */
    public Integer getMaxOutputTokens() {
        return maxOutputTokens;
    }

    /** 设置最大输出 token 数。 */
    public void setMaxOutputTokens(Integer maxOutputTokens) {
        this.maxOutputTokens = maxOutputTokens;
    }
}
