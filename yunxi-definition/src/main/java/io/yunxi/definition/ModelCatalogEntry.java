package io.yunxi.definition;

/**
 * 模型目录条目（管理端可写的治理配置，ConfigCenter 持久化）。
 *
 * <p>模型目录的唯一权威存储：Web 管理端经 {@code /v1/admin/model-catalog/**} 写入，经 ConfigCenter
 * 落 PostgreSQL 并跨实例失效广播。运行时经框架 {@code ModelRegistry} 翻译注册后按调用期路由解析，
 * 更新条目即热生效（框架注册表驱逐缓存），无需重启。
 *
 * <p>v1 仅支持 OpenAI 兼容端点（provider=openai-compatible）；api-key 在库中为明文
 * 掩码投影是管理端展示层职责，不在真相源做。
 *
 * <p>端点来源有两种声明形态：显式 {@link #baseUrl}（自定义端点）或环境变量名 {@link #baseUrlEnv}
 * （env-based 条目），二者互斥，均为空表示走框架 provider 默认端点。</p>
 */
public record ModelCatalogEntry(
        /** 目录逻辑名（kind 内唯一，路由与绑定按此引用）。 */
        String logicalName,
        /** Provider 类型：v1 自定义条目仅 openai-compatible；种子条目沿用框架 providerId（openai / dashscope / ollama）。 */
        String provider,
        /** 上游 API 的模型名（如 qwen3.8-flash）。 */
        String modelName,
        /** OpenAI 兼容端点 base-url；null 表示走框架 provider 默认端点（env 注入）。 */
        String baseUrl,
        /**
         * 承载端点（base URL）的环境变量名（env-based 条目的端点来源声明，如 OPENAI_BASE_URL）；
         * 与 {@link #baseUrl} 二选一，均为空表示走框架 provider 默认端点。
         *
         * <p>该字段是端点来源的声明与展示依据：运行期端点由框架 provider 按其自身约定从环境变量读取，
         * 本字段不参与端点解析。</p>
         */
        String baseUrlEnv,
        /** API key 明文（自定义条目；真相源存明文，管理端展示走 {@link #maskedApiKey()}）；null 表示走 {@link #apiKeyEnv}。 */
        String apiKey,
        /** 承载 API Key 的环境变量名（env-based 条目）；与 {@link #apiKey} 二选一，本地模型可均为空。 */
        String apiKeyEnv,
        /** 用途类型：llm / decision / embedding。 */
        String type,
        /** 成本档（cheap / standard / premium，选型元数据）。 */
        String costTier,
        /** 上下文窗口（token 估算用）；0 表示未知。 */
        int contextWindow) {

    /** 构造校验：逻辑名 / provider / 模型名 / type 必填；可选来源字段的空白值按未声明归一为 null。 */
    public ModelCatalogEntry {
        if (logicalName == null || logicalName.isBlank()) {
            throw new IllegalArgumentException("logicalName must not be blank");
        }
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("provider must not be blank");
        }
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("modelName must not be blank");
        }
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("type must not be blank");
        }
        baseUrl = blankToNull(baseUrl);
        baseUrlEnv = blankToNull(baseUrlEnv);
        apiKey = blankToNull(apiKey);
        apiKeyEnv = blankToNull(apiKeyEnv);
    }

    /** 空白字符串按未声明处理（表单空值与不填等价，避免空串被当作已声明的来源）。 */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** ConfigCenter 条目键（逻辑名）。 */
    public String itemId() {
        return logicalName;
    }

    /** 掩码投影：保留前后各 4 字符，中间以 **** 代替；不足 8 字符全掩码。 */
    public String maskedApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        if (apiKey.length() <= 8) {
            return "****";
        }
        return apiKey.substring(0, 4) + "****" + apiKey.substring(apiKey.length() - 4);
    }
}
