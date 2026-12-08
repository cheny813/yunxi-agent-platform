-- H2（MySQL 兼容模式）测试预建表：仅预建 yunxi 自有表。
-- 框架基础表（store/session/snapshot）与技能表由框架 dialect 自动建表 + 校验；
-- 本脚本不重复定义它们，避免手抄 DDL 与框架版本漂移（框架 schema 校验会精确比对列）。
-- 生产对应脚本：deploy/infra/init/skill-store.sql

CREATE TABLE IF NOT EXISTS skill_usage_event (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  skill_name VARCHAR(255) NOT NULL,
  tenant_id VARCHAR(64),
  user_id VARCHAR(128),
  event_type VARCHAR(16) NOT NULL,
  occurred_at TIMESTAMP NOT NULL,
  INDEX idx_skill_name (skill_name)
);
