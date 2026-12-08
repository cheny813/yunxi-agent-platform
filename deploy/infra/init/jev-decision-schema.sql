-- ============================================================
-- JEV 决策记录表（内容安全与运行后评测）
-- ============================================================
-- 用途：把 Guardrail / TraceEval 的结构化判定落到 MySQL，供管理页面做
--       安全事件列表、质量趋势、模型效果对比、延迟监控。
-- 边界：只存脱敏摘要（hazard/metric id + 分数 + 短理由），不存用户原文；
--       原始内容留在 TraceStore / OTel（短 TTL）。
--
-- 生效方式：与 nutrition-schema.sql 一样由 docker compose 挂载到 mysql 的
--   /docker-entrypoint-initdb.d/（数据卷首次初始化自动执行）；存量库可手动执行。
-- 注意：应用侧不建表（Java 源码无任何 DDL），表只由本脚本创建；漏挂脚本时
--   相关写入会因表缺失而失败，属显式故障而非静默降级。
-- ============================================================

CREATE DATABASE IF NOT EXISTS yunxi_agent_platform
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE yunxi_agent_platform;

CREATE TABLE IF NOT EXISTS yunxi_jev_decision (
  id                BIGINT       NOT NULL AUTO_INCREMENT                COMMENT '自增主键',
  trace_id          VARCHAR(128)                                       COMMENT '链路追踪 ID，关联 TraceStore / OTel',
  tenant_id         VARCHAR(128)                                       COMMENT '租户 ID，管理面按租户过滤',
  app_id            VARCHAR(128)                                       COMMENT '调用方应用 ID',
  user_id           VARCHAR(128)                                       COMMENT '终端用户 ID',
  agent_id          VARCHAR(255)                                       COMMENT '被评测的 Agent 定义 ID',
  agent_version     VARCHAR(64)                                        COMMENT '被评测的 Agent 版本号',
  stage             VARCHAR(32)  NOT NULL                              COMMENT '评测阶段：INPUT_GUARD / OUTPUT_GUARD / TRACE_EVAL',
  decision          VARCHAR(32)  NOT NULL                              COMMENT '判定结果：PASS / REVIEW / BLOCK / SUPPORT / EVAL_FAIL / ERROR（ERROR=判定链路超时或不可用）',
  hazard_or_metric  VARCHAR(512)                                       COMMENT '触发的 hazard 或 metric ID（逗号分隔）',
  scores            TEXT                                               COMMENT '各判定项分数 JSON，如 {"jailbreak":0.95}',
  reason            TEXT                                               COMMENT '脱敏判定摘要，不含用户提问/回复原文',
  judge_model       VARCHAR(255)                                       COMMENT '执行判定的模型 ID，用于模型效果对比',
  latency_ms        BIGINT                                             COMMENT '判定耗时（毫秒）',
  created_at        TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '判定发生时间（微秒精度）',
  PRIMARY KEY (id),
  KEY idx_jev_tenant_time (tenant_id, created_at)       COMMENT '按租户查安全事件',
  KEY idx_jev_stage_decision (stage, decision, created_at) COMMENT '按阶段/结果统计趋势',
  KEY idx_jev_trace (trace_id)                           COMMENT '按 trace 关联明细',
  KEY idx_jev_model_stage (judge_model, stage, created_at) COMMENT '模型效果对比'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'JEV 内容安全与运行后评测决策记录';
