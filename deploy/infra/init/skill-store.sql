-- yunxi 技能仓库表结构（复用调度 MySQL）
--
-- 对应框架 io.agentscope.extensions.jdbc 的 JdbcAgentSkillRepository。
-- 技能表（agentscope_skills / agentscope_skill_resources）的 DDL 真相在框架 MysqlDialect 内，
-- 功能启用时框架 dialect build() 自动建表并校验 schema——本文件这些表的定义仅作部署期参考，
-- 字段须与框架版本保持一致（框架升级时同步复核）。
-- 表前缀默认 agentscope_（与框架 AbstractJdbcDialect 默认前缀一致）；请勿改前缀，否则 schema 校验失败。
-- 在调度 MySQL 中执行本文件即可（与 deploy/infra/init/quartz-tables.sql 同库，互不冲突）。
-- 启用：yunxi.skill.jdbc.enabled=true + yunxi.skill.jdbc.url 指向本 MySQL（与调度库同连接参数）。

-- 注意：框架基础表（agentscope_store / agentscope_sessions / agentscope_snapshots）
-- 也由框架自动建表，本文件不重复定义。
-- skill_usage_event 是 yunxi 自有表：已删除 Java 侧建表，由本文件统一创建。

CREATE TABLE IF NOT EXISTS agentscope_skills (
  id            BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '自增主键',
  namespace     VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL DEFAULT 'default' COMMENT '技能命名空间，同一调度库内隔离不同来源/租户的技能',
  name          VARCHAR(255) NOT NULL COMMENT '技能名称（同一 namespace 内唯一）',
  description   TEXT         NOT NULL COMMENT '技能描述',
  skill_content LONGTEXT     NOT NULL COMMENT '技能内容（SKILL.md 等序列化后的完整定义）',
  source        VARCHAR(255) NOT NULL COMMENT '技能来源标识（如 git / jdbc / builtin）',
  metadata_json LONGTEXT     NULL COMMENT '技能元数据（JSON，可空）',
  created_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updated_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
  UNIQUE KEY uk_namespace_name (namespace, name)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT='技能定义主表（覆盖式 upsert，同一 namespace+name 唯一，无历史版本行）';

CREATE TABLE IF NOT EXISTS agentscope_skill_resources (
  id               BIGINT       NOT NULL COMMENT '关联 agentscope_skills.id',
  namespace        VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL DEFAULT 'default' COMMENT '技能命名空间，冗余存储以便按命名空间检索',
  resource_path    VARCHAR(500) NOT NULL COMMENT '资源相对路径（如技能目录内的子文件路径）',
  resource_content LONGTEXT     NOT NULL COMMENT '资源文件内容',
  created_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updated_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
  PRIMARY KEY (id, resource_path),
  INDEX idx_namespace (namespace),
  FOREIGN KEY (id) REFERENCES agentscope_skills (id) ON DELETE CASCADE
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT='技能附属资源表：存储技能目录内的子文件（代码/示例/附件等）';

-- 技能使用事件表（yunxi 产品平面）：技能使用遥测的单一真相源。
-- 本文件是该表的唯一建表来源；JdbcSkillUseEventStore 只读写、不建表。
-- append-only：记录语义为「调用意向」（onActing 进入即记，不区分调用成败）。
-- 启用：yunxi.muse.usage.enabled=true（复用本库 skillStoreDataSource）。
CREATE TABLE IF NOT EXISTS skill_usage_event (
  id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '自增主键',
  skill_name  VARCHAR(255) NOT NULL COMMENT '技能名（与模型提交清单同口径）',
  tenant_id   VARCHAR(64)  NULL COMMENT '租户 id（admit 绑定，可为空）',
  user_id     VARCHAR(128) NULL COMMENT '触发用户 id（RuntimeContext，可为空）',
  event_type  VARCHAR(16)  NOT NULL COMMENT '事件类型：VIEW（内容加载）/ USE（显式调用）',
  occurred_at TIMESTAMP    NOT NULL COMMENT '事件时间',
  INDEX idx_skill_name (skill_name)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT='技能使用事件表（append-only，聚合出 useCount 与 distinctUsers）';
