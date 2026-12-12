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
