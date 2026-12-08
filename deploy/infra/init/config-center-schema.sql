-- ============================================================
-- 配置中心表（ConfigCenter 的 MySQL 后端）
-- ============================================================
-- 用途：存放 AgentSpec / 租户 / 租户-Agent 分配 / 配置片段四类数据，
--       主键 (kind, item_id)，payload 为 JSON 文本。应用启动全量加载到内存镜像，
--       变更经跨实例失效广播刷新，MySQL 是唯一真相源。
--
-- 表名规则：默认 yunxi_config；若通过 YUNXI_CONFIG_TABLE_PREFIX 改了前缀，
--           本脚本的表名须同步修改（部署期显式约束）。
-- 生效方式：docker compose 首次初始化自动执行；存量库可手动执行本文件。
-- ============================================================

CREATE DATABASE IF NOT EXISTS yunxi_agent_platform
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE yunxi_agent_platform;

CREATE TABLE IF NOT EXISTS yunxi_config (
  kind       VARCHAR(64)  NOT NULL COMMENT '配置类型：agent_spec / tenant / tenant_allocation / fragment',
  item_id    VARCHAR(255) NOT NULL COMMENT '配置条目 ID（Agent ID / 租户 ID / __global__ / 片段 ID）',
  payload    TEXT         NOT NULL COMMENT '配置内容 JSON（对应各类型的数据结构）',
  updated_at VARCHAR(64)  NOT NULL COMMENT '最后更新时间戳（版本比较/失效判定用）',
  PRIMARY KEY (kind, item_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '配置中心单一真相源';

-- 变更信号日志：与配置数据写入在同一本地事务提交，保证数据与信号同生共死。
-- 数据与信号同生共死：进程在 commit 前后崩溃都不会留下"数据已变、信号永缺"的孤行。
-- follower 按 seq 升序回放，游标只在按 kind 重载成功后前移。
CREATE TABLE IF NOT EXISTS yunxi_config_change_log (
  seq     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '单调递增序号，follower 游标',
  kind    VARCHAR(64)  NOT NULL COMMENT '变更的配置族（tenant / agent 等）',
  item_id VARCHAR(255) NOT NULL COMMENT '变更条目 ID（与 yunxi_config.item_id 一致）',
  op      VARCHAR(16)  NOT NULL COMMENT '操作类型：UPSERT / DELETE',
  ts      VARCHAR(64)  NOT NULL COMMENT '变更时间戳（ISO-8601）',
  PRIMARY KEY (seq),
  KEY idx_kind_seq (kind, seq)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '配置变更信号日志（与数据同事务）';
