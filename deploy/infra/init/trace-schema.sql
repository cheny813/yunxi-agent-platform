-- ============================================================
-- 轨迹表：Agent 轨迹（一次用户轮次的 span 集合）唯一持久化出口
-- ============================================================
CREATE TABLE IF NOT EXISTS yunxi_trace (
  trace_id   VARCHAR(128) NOT NULL,
  tenant_id  VARCHAR(128) NOT NULL,
  user_id    VARCHAR(255) NOT NULL,
  session_id VARCHAR(255) NOT NULL,
  created_at VARCHAR(40) NOT NULL,
  spans_json TEXT NOT NULL,
  span_count INT NOT NULL DEFAULT 0,
  status VARCHAR(16) NOT NULL DEFAULT 'OK',
  error_count INT NOT NULL DEFAULT 0,
  duration_ms BIGINT NOT NULL DEFAULT 0,
  root_error VARCHAR(500) NOT NULL DEFAULT '',
  entry_name VARCHAR(255) NOT NULL DEFAULT '',
  source VARCHAR(32) NOT NULL DEFAULT 'agent',
  PRIMARY KEY (trace_id)
);

COMMENT ON TABLE yunxi_trace IS 'Agent 轨迹：一次用户轮次的 span 集合，运行时写入、管理端只读查询/回放，按保留期清理防止无界增长';
COMMENT ON COLUMN yunxi_trace.trace_id IS '轨迹主键，同 traceId 写入幂等覆盖';
COMMENT ON COLUMN yunxi_trace.tenant_id IS '归属租户（管理端查询强制过滤）';
COMMENT ON COLUMN yunxi_trace.user_id IS '终端用户标识';
COMMENT ON COLUMN yunxi_trace.session_id IS '平台会话标识';
COMMENT ON COLUMN yunxi_trace.created_at IS '轨迹创建时刻 ISO-8601 字符串（同格式字典序与时间序一致）';
COMMENT ON COLUMN yunxi_trace.spans_json IS 'span 集合 JSON 数组';
COMMENT ON COLUMN yunxi_trace.span_count IS 'span 数量（列表页展示计数；spans 正文经单条详情按需读取）';

-- 既有部署升级（本文件 CREATE TABLE IF NOT EXISTS 不会为存量表补列）：
-- ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS span_count INT NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_trace_tenant_created
  ON yunxi_trace (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_trace_tenant_session
  ON yunxi_trace (tenant_id, session_id);
CREATE INDEX IF NOT EXISTS idx_trace_tenant_user
  ON yunxi_trace (tenant_id, user_id);

-- 存量库幂等升级：轨迹概要列（整体终态与错误节点数分开存储），索引必须建在所有补列之后
ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS status VARCHAR(16) NOT NULL DEFAULT 'OK';
ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS error_count INT NOT NULL DEFAULT 0;
ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS duration_ms BIGINT NOT NULL DEFAULT 0;
ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS root_error VARCHAR(500) NOT NULL DEFAULT '';
ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS entry_name VARCHAR(255) NOT NULL DEFAULT '';
ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS source VARCHAR(32) NOT NULL DEFAULT 'agent';

CREATE INDEX IF NOT EXISTS idx_trace_tenant_status_created
  ON yunxi_trace (tenant_id, status, created_at);

-- AI 诊断结论快照表（原始故障事实仍以 yunxi_trace 为准，本表仅缓存分析结果）
CREATE TABLE IF NOT EXISTS yunxi_diagnosis_record (
  trace_id VARCHAR(128) NOT NULL,
  tenant_id VARCHAR(128) NOT NULL,
  mode VARCHAR(32) NOT NULL,
  result_json TEXT NOT NULL,
  model_id VARCHAR(255) NOT NULL DEFAULT '',
  input_tokens BIGINT NOT NULL DEFAULT 0,
  output_tokens BIGINT NOT NULL DEFAULT 0,
  cost_micros BIGINT NOT NULL DEFAULT 0,
  trace_hash VARCHAR(64) NOT NULL DEFAULT '',
  operator VARCHAR(128) NOT NULL DEFAULT '',
  created_at VARCHAR(40) NOT NULL,
  PRIMARY KEY (trace_id, tenant_id)
);

CREATE INDEX IF NOT EXISTS idx_diagnosis_record_tenant_time
  ON yunxi_diagnosis_record (tenant_id, created_at);
