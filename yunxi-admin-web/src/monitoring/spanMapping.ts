import type { ReadableSpan } from '@opentelemetry/sdk-trace'

/** 上报给后端浏览器 span 清洗接口的纯 JSON 结构。 */
export interface BackendSpanPayload {
  traceId: string
  name: string
  spanId: string
  parentSpanId: string
  status: string
  statusDescription: string
  startEpochNanos: number
  endEpochNanos: number
  instrumentation: string
  source: string
  attributes: Record<string, string | number | boolean>
  events: { name: string; epochNanos: number; attributes: Record<string, string> }[]
}

const SELF_OBSERVABILITY_PATTERNS: readonly RegExp[] = [
  /\/v1\/admin\/observability\/browser-spans/,
  /\/actuator(?:\/|$)/,
  /\/v1\/admin\/traces(?:\?|$)/,
  /\/v1\/admin\/traces\/[^/?#]+(?:\?|#|$)/,
  /\/v1\/admin\/traces\/[^/?#]+\/replay(?:\?|#|$)/,
  /\/v1\/admin\/diagnostics\/problems(?:\?|#|$)/,
]

/** 供 FetchInstrumentation.ignoreUrls 使用的正则列表（防上报自循环与查询自污染）。 */
export const BROWSER_OTEL_IGNORE_URLS: readonly RegExp[] = SELF_OBSERVABILITY_PATTERNS

/** 判断 URL 是否属于自观测噪声端点（不上报为浏览器 fetch span）。 */
export function isSelfObservabilityUrl(url: string): boolean {
  return SELF_OBSERVABILITY_PATTERNS.some((pattern) => pattern.test(url))
}

/** 剥离 URL 中的 query 与 fragment，只保留 pathname。 */
export function sanitizeTraceUrl(url: string): string {
  try {
    return new URL(url, 'http://yunxi.local').pathname
  } catch {
    return url.split('?')[0].split('#')[0]
  }
}

/** hrTime [秒, 纳秒] 转 epoch 纳秒整数。 */
export function hrTimeToEpochNanos(hrTime: readonly [number, number]): number {
  return Math.round(hrTime[0] * 1e9 + hrTime[1])
}

/** 无父或全 0 父 spanId 归一为空串。 */
export function normalizeParentSpanId(spanId: string | null | undefined): string {
  if (!spanId || /^0+$/.test(spanId)) return ''
  return spanId
}

function redactSecrets(text: string): string {
  return text
    .replace(/sk-[A-Za-z0-9_-]{6,}/g, '****')
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]+/gi, 'Bearer ****')
}

const ALLOWED_SPAN_ATTRIBUTES = new Set([
  'http.request.method',
  'http.method',
  'http.response.status_code',
  'http.status_code',
  'http.route',
  'http.target',
  'url.path',
  'error.type',
  'component.name',
  'vue.info',
  'app.version',
])

function mapSpanStatus(code: number): string {
  if (code === 2) return 'ERROR'
  if (code === 1) return 'OK'
  return 'UNSET'
}

/** 把 OTel ReadableSpan 白名单映射为后端 span JSON，剔除凭证、query 与提示词正文。 */
export function toBackendSpan(span: ReadableSpan): BackendSpanPayload {
  const attributes: Record<string, string | number | boolean> = {}
  for (const [key, value] of Object.entries(span.attributes ?? {})) {
    if (!ALLOWED_SPAN_ATTRIBUTES.has(key)) continue
    if (typeof value === 'string') {
      attributes[key] = key === 'http.target' || key === 'url.path'
        ? sanitizeTraceUrl(value).slice(0, 200)
        : redactSecrets(value).slice(0, 200)
    } else if (typeof value === 'number' || typeof value === 'boolean') {
      attributes[key] = value
    }
  }

  const events: BackendSpanPayload['events'] = []
  for (const event of span.events ?? []) {
    const raw = event.attributes ?? {}
    const clean: Record<string, string> = {}
    if (typeof raw['exception.type'] === 'string') clean['exception.type'] = raw['exception.type'].slice(0, 200)
    if (typeof raw['exception.message'] === 'string') {
      clean['exception.message'] = redactSecrets(raw['exception.message']).slice(0, 500)
    }
    if (typeof raw['exception.stacktrace'] === 'string') {
      clean['exception.stacktrace'] = redactSecrets(raw['exception.stacktrace']).slice(0, 1500)
    }
    if (Object.keys(clean).length > 0) {
      events.push({
        name: String(event.name ?? 'exception').slice(0, 100),
        epochNanos: hrTimeToEpochNanos(event.time),
        attributes: clean,
      })
    }
  }

  return {
    traceId: span.spanContext().traceId,
    name: String(span.name ?? '').slice(0, 200),
    spanId: span.spanContext().spanId,
    parentSpanId: normalizeParentSpanId(span.parentSpanContext?.spanId),
    status: mapSpanStatus(span.status?.code ?? 0),
    statusDescription: span.status?.message ? redactSecrets(span.status.message).slice(0, 500) : '',
    startEpochNanos: hrTimeToEpochNanos(span.startTime),
    endEpochNanos: hrTimeToEpochNanos(span.endTime),
    instrumentation: String(span.instrumentationScope?.name ?? 'browser'),
    source: 'browser',
    attributes,
    events,
  }
}
