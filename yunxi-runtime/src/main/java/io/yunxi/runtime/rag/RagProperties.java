package io.yunxi.runtime.rag;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * RAG 检索相关配置（外部化，前缀 {@code yunxi.rag}）。
 *
 * <p>向量检索所需的 Milvus 连接与 Ollama 嵌入服务均由此驱动，默认指向本机
 * docker-compose 预置的 Milvus(19530) 与 Ollama(bge-m3, 11434) 实例。
 */
@Component
@ConfigurationProperties(prefix = "yunxi.rag")
public class RagProperties {

    /** 是否启用 RAG 检索（启用后默认走向量检索）。 */
    private boolean enabled = true;

    /** rag_retrieve 默认返回条数。 */
    private int defaultTopK = 5;

    /** Milvus 向量库连接配置。 */
    private final Milvus milvus = new Milvus();

    /** Ollama 嵌入服务配置。 */
    private final Embedding embedding = new Embedding();

    /** 返回是否启用 RAG 检索。 */
    public boolean isEnabled() {
        return enabled;
    }

    /** 设置是否启用 RAG 检索。 */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** 返回 rag_retrieve 默认返回条数。 */
    public int getDefaultTopK() {
        return defaultTopK;
    }

    /** 设置 rag_retrieve 默认返回条数。 */
    public void setDefaultTopK(int defaultTopK) {
        this.defaultTopK = defaultTopK;
    }

    /**
     * 平台级 RAG 集合白名单（简单版权限回读）。非空时 {@code rag_retrieve} 仅允许访问清单内集合，
     * 拒绝其余（防止读取未授权知识库集合）。缺省空 = 不限制。
     * 注：本版为平台级全局白名单；按 agent 粒度的授权需先接线 RuntimeContext 的 agentId 注入
     * （当前执行流未在 RuntimeContext 富化 agentId），留后续增强。
     */
    private List<String> allowedCollections = List.of();

    /** 返回平台级集合白名单。 */
    public List<String> getAllowedCollections() {
        return allowedCollections;
    }

    /** 设置平台级集合白名单。 */
    public void setAllowedCollections(List<String> allowedCollections) {
        this.allowedCollections = allowedCollections;
    }

    /** 返回 Milvus 连接配置。 */
    public Milvus getMilvus() {
        return milvus;
    }

    /** 返回 Ollama 嵌入配置。 */
    public Embedding getEmbedding() {
        return embedding;
    }

    /** Milvus 向量库连接配置。 */
    public static class Milvus {
        /** Milvus 服务主机名。 */
        private String host = "localhost";
        /** Milvus 服务端口。 */
        private int port = 19530;
        /** 连接用户名。 */
        private String username = "root";
        /** 连接密码。 */
        private String password = "Milvus";
        /** 连接的数据库名。 */
        private String database = "default";
        /** 集合名前缀。 */
        private String collectionPrefix = "yunxi_rag";
        /** bge-m3 输出维度。 */
        private int dimension = 1024;

        /** 返回 Milvus 主机名。 */
        public String getHost() {
            return host;
        }

        /** 设置 Milvus 主机名。 */
        public void setHost(String host) {
            this.host = host;
        }

        /** 返回 Milvus 端口。 */
        public int getPort() {
            return port;
        }

        /** 设置 Milvus 端口。 */
        public void setPort(int port) {
            this.port = port;
        }

        /** 返回用户名。 */
        public String getUsername() {
            return username;
        }

        /** 设置用户名。 */
        public void setUsername(String username) {
            this.username = username;
        }

        /** 返回密码。 */
        public String getPassword() {
            return password;
        }

        /** 设置密码。 */
        public void setPassword(String password) {
            this.password = password;
        }

        /** 返回数据库名。 */
        public String getDatabase() {
            return database;
        }

        /** 设置数据库名。 */
        public void setDatabase(String database) {
            this.database = database;
        }

        /** 返回集合名前缀。 */
        public String getCollectionPrefix() {
            return collectionPrefix;
        }

        /** 设置集合名前缀。 */
        public void setCollectionPrefix(String collectionPrefix) {
            this.collectionPrefix = collectionPrefix;
        }

        /** 返回向量维度。 */
        public int getDimension() {
            return dimension;
        }

        /** 设置向量维度。 */
        public void setDimension(int dimension) {
            this.dimension = dimension;
        }
    }

    /** Ollama 嵌入服务配置。 */
    public static class Embedding {
        /** Ollama 服务主机名。 */
        private String host = "localhost";
        /** Ollama 服务端口。 */
        private int port = 11434;
        /** 嵌入模型名。 */
        private String model = "bge-m3";

        /** 返回 Ollama 主机名。 */
        public String getHost() {
            return host;
        }

        /** 设置 Ollama 主机名。 */
        public void setHost(String host) {
            this.host = host;
        }

        /** 返回 Ollama 端口。 */
        public int getPort() {
            return port;
        }

        /** 设置 Ollama 端口。 */
        public void setPort(int port) {
            this.port = port;
        }

        /** 返回嵌入模型名。 */
        public String getModel() {
            return model;
        }

        /** 设置嵌入模型名。 */
        public void setModel(String model) {
            this.model = model;
        }
    }
}
