/**
 * 管理面时间显示的单一真相源。
 *
 * 平台侧时间字段由 Jackson 按 ISO-8601 序列化（`Instant` 带纳秒精度，如
 * `2026-12-08T01:05:47.078087400Z`），直接输出原始串不便阅读；这里统一换算为
 * 本地时区的 `YYYY-MM-DD HH:mm:ss`。
 */

/** 匹配 ISO-8601 瞬时串：日期时间 + 可选小数秒（1~9 位）+ 可选时区（Z 或偏移量）。 */
const ISO_PATTERN = /^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:\d{2})?$/

/** 把 ISO-8601 时间串格式化为本地时区的 `YYYY-MM-DD HH:mm:ss`；空值显示为 `-`，非法串原样返回。 */
export function formatDateTime(value?: string | null): string {
  if (!value) return '-'
  const parsed = parseInstant(value)
  if (!parsed) return value
  const pad = (part: number) => String(part).padStart(2, '0')
  return `${parsed.getFullYear()}-${pad(parsed.getMonth() + 1)}-${pad(parsed.getDate())} `
    + `${pad(parsed.getHours())}:${pad(parsed.getMinutes())}:${pad(parsed.getSeconds())}`
}

/** 宽容解析：纳秒精度超出 Date 可解析的毫秒位宽，先截断到 3 位；解析失败返回 null。 */
function parseInstant(value: string): Date | null {
  const match = ISO_PATTERN.exec(value)
  const normalized = match
    ? `${match[1]}.${(match[2] ?? '000').slice(0, 3).padEnd(3, '0')}${match[3] ?? 'Z'}`
    : value
  const parsed = new Date(normalized)
  return Number.isNaN(parsed.getTime()) ? null : parsed
}

/**
 * 账期边界在 DB 里是定宽 ISO 字符串、按字典序比较。下面两个函数只换分隔符，
 * 不换时区：把 `2026-06-01T00:00:00Z` 显示成本地时区会平移账期起点，导致对账错位。
 */
const WALL_CLOCK_PATTERN = /^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2}:\d{2})(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})?$/

/** 定宽 ISO 账期串 → `YYYY-MM-DD HH:mm:ss` 墙钟写法（原样保留日期时间数字）。 */
export function isoToWallClock(value?: string | null): string {
  if (!value) return ''
  const match = WALL_CLOCK_PATTERN.exec(value)
  return match ? `${match[1]} ${match[2]}` : value
}

/** `YYYY-MM-DD HH:mm:ss` 墙钟写法 → 定宽 ISO `YYYY-MM-DDTHH:mm:ssZ`（不做时区换算）。 */
export function wallClockToIso(value?: string | Date | null): string {
  if (!value || typeof value !== 'string') return ''
  const match = WALL_CLOCK_PATTERN.exec(value)
  return match ? `${match[1]}T${match[2]}Z` : ''
}
