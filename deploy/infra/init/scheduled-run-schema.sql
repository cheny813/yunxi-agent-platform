-- ============================================================
-- 调度执行记录表：append-only，每次调度触发终态落库（此前结果被静默丢弃的闭环缺口）
-- ============================================================
CREATE DATABASE IF NOT EXISTS `yunxi_agent_platform`;
USE `yunxi_agent_platform`;

CREATE TABLE IF NOT EXISTS `yunxi_scheduled_run` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `agent_id` VARCHAR(255) NOT NULL COMMENT '被触发的 Agent',
  `user_id` VARCHAR(255) NOT NULL COMMENT '触发身份（调度段声明）',
  `session_id` VARCHAR(255) NOT NULL COMMENT '调度会话标识 scheduled:<agentId>',
  `tenant_id` VARCHAR(128) NOT NULL COMMENT '归属租户',
  `status` VARCHAR(32) NOT NULL COMMENT '终态状态 OK / EXECUTION_ERROR / REJECTED 等',
  `error_code` VARCHAR(64) NOT NULL COMMENT '机器可读错误码，成功为空串',
  `description` TEXT NOT NULL COMMENT '人类可读结果描述',
  `text` MEDIUMTEXT COMMENT 'Agent 最终回复文本，失败为 NULL',
  `started_at` VARCHAR(40) NOT NULL COMMENT '执行起始 ISO-8601',
  `finished_at` VARCHAR(40) NOT NULL COMMENT '执行结束 ISO-8601',
  `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_run_tenant_agent` (`tenant_id`, `agent_id`),
  KEY `idx_run_finished_at` (`finished_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='调度执行记录';
