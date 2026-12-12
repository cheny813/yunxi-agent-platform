-- yunxi 技能仓库表结构（复用调度 PostgreSQL）
--
-- 对应框架 io.agentscope.extensions.jdbc 的 JdbcAgentSkillRepository 与
-- io.agentscope.core.skill.repository.postgresql.PostgresSkillRepository。
-- 技能表由框架在功能启用时校验/建表；本文件提供部署期等价 DDL，字段与框架版本保持一致。
-- 表前缀默认 agentscope_；请勿改前缀，否则 schema 校验失败。
-- 启用：yunxi.skill.jdbc.enabled=true + yunxi.skill.jdbc.url 指向本库。

-- 注意：框架基础表（agentscope_store / agentscope_sessions / agentscope_snapshots）
-- 也由框架自动建表，本文件不重复定义。
-- skill_usage_event 是 yunxi 自有表：已删除 Java 侧建表，由本文件统一创建。

CREATE TABLE IF NOT EXISTS agentscope_skills (
  id            BIGSERIAL PRIMARY KEY,
  namespace     VARCHAR(64) NOT NULL DEFAULT 'default',
  name          VARCHAR(255) NOT NULL,
  description   TEXT NOT NULL,
  skill_content TEXT NOT NULL,
  source        VARCHAR(255) NOT NULL,
  metadata_json TEXT,
  created_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  updated_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (namespace, name)
);

COMMENT ON TABLE agentscope_skills IS '技能定义主表：覆盖式 upsert，同一 namespace+name 唯一，无历史版本行';
COMMENT ON COLUMN agentscope_skills.id IS '自增主键';
COMMENT ON COLUMN agentscope_skills.namespace IS '技能命名空间，同一库内隔离不同来源/租户的技能';
COMMENT ON COLUMN agentscope_skills.name IS '技能名称（同一 namespace 内唯一）';
COMMENT ON COLUMN agentscope_skills.description IS '技能描述';
COMMENT ON COLUMN agentscope_skills.skill_content IS '技能内容（SKILL.md 等序列化后的完整定义）';
COMMENT ON COLUMN agentscope_skills.source IS '技能来源标识（如 git / jdbc / builtin）';
COMMENT ON COLUMN agentscope_skills.metadata_json IS '技能元数据 JSON（可空）';
COMMENT ON COLUMN agentscope_skills.created_at IS '创建时间';
COMMENT ON COLUMN agentscope_skills.updated_at IS '最后更新时间';

CREATE TABLE IF NOT EXISTS agentscope_skill_resources (
  id               BIGINT NOT NULL,
  namespace        VARCHAR(64) NOT NULL DEFAULT 'default',
  resource_path    VARCHAR(500) NOT NULL,
  resource_content TEXT NOT NULL,
  created_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  updated_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id, resource_path),
  FOREIGN KEY (id) REFERENCES agentscope_skills (id) ON DELETE CASCADE
);

COMMENT ON TABLE agentscope_skill_resources IS '技能附属资源表：存储技能目录内的子文件（代码/示例/附件等）';
COMMENT ON COLUMN agentscope_skill_resources.id IS '关联 agentscope_skills.id';
COMMENT ON COLUMN agentscope_skill_resources.namespace IS '技能命名空间，冗余存储以便按命名空间检索';
COMMENT ON COLUMN agentscope_skill_resources.resource_path IS '资源相对路径（如技能目录内的子文件路径）';
COMMENT ON COLUMN agentscope_skill_resources.resource_content IS '资源文件内容';
COMMENT ON COLUMN agentscope_skill_resources.created_at IS '创建时间';
COMMENT ON COLUMN agentscope_skill_resources.updated_at IS '最后更新时间';

CREATE INDEX IF NOT EXISTS idx_skill_resource_namespace
  ON agentscope_skill_resources (namespace);

-- 技能使用事件表（yunxi 产品平面）：技能使用遥测的单一真相源。
-- 本文件是该表的唯一建表来源；JdbcSkillUseEventStore 只读写、不建表。
-- append-only：记录语义为「调用意向」（onActing 进入即记，不区分调用成败）。
-- 启用：yunxi.muse.usage.enabled=true（复用本库 skillStoreDataSource）。
CREATE TABLE IF NOT EXISTS skill_usage_event (
  id          BIGSERIAL PRIMARY KEY,
  skill_name  VARCHAR(255) NOT NULL,
  tenant_id   VARCHAR(64),
  user_id     VARCHAR(128),
  event_type  VARCHAR(16) NOT NULL,
  occurred_at TIMESTAMP NOT NULL
);

COMMENT ON TABLE skill_usage_event IS '技能使用事件表（append-only，聚合出 useCount 与 distinctUsers）';
COMMENT ON COLUMN skill_usage_event.id IS '自增主键';
COMMENT ON COLUMN skill_usage_event.skill_name IS '技能名（与模型提交清单同口径）';
COMMENT ON COLUMN skill_usage_event.tenant_id IS '租户 id（admit 绑定，可为空）';
COMMENT ON COLUMN skill_usage_event.user_id IS '触发用户 id（RuntimeContext，可为空）';
COMMENT ON COLUMN skill_usage_event.event_type IS '事件类型：VIEW（内容加载）/ USE（显式调用）';
COMMENT ON COLUMN skill_usage_event.occurred_at IS '事件时间';

CREATE INDEX IF NOT EXISTS idx_skill_usage_skill_name
  ON skill_usage_event (skill_name);
