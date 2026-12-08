-- ============================================================
-- 控制面管理操作审计表：append-only，高频写，与 ConfigCenter 单表隔离
-- ============================================================
CREATE DATABASE IF NOT EXISTS `yunxi_agent_platform`;
USE `yunxi_agent_platform`;

CREATE TABLE IF NOT EXISTS `yunxi_admin_audit` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `event_at` VARCHAR(40) NOT NULL COMMENT '事件时间 ISO-8601',
  `operator` VARCHAR(255) NOT NULL COMMENT '操作者（管理主体名或 JWT sub）',
  `tenant_id` VARCHAR(128) NOT NULL COMMENT '归属租户',
  `action` VARCHAR(128) NOT NULL COMMENT '动作标识，如 application.register / credential.rotate',
  `target` VARCHAR(255) NOT NULL COMMENT '目标对象标识（appId / keyId / agentId）',
  `outcome` VARCHAR(32) NOT NULL COMMENT '结果 SUCCESS / DENIED / FAILURE',
  `payload_json` TEXT NOT NULL COMMENT '附加结构化字段 JSON（不含密钥明文）',
  `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_audit_tenant_action` (`tenant_id`, `action`),
  KEY `idx_audit_target` (`target`),
  KEY `idx_audit_event_at` (`event_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='控制面管理操作审计';
