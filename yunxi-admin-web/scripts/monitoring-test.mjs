import test from 'node:test'
import assert from 'node:assert/strict'
import {
  BROWSER_OTEL_IGNORE_URLS,
  hrTimeToEpochNanos,
  isSelfObservabilityUrl,
  normalizeParentSpanId,
  sanitizeTraceUrl,
  toBackendSpan,
} from '../src/monitoring/spanMapping.ts'

test('self-observability ignore rules cover noise endpoints but keep action/diagnosis APIs', () => {
  assert.equal(isSelfObservabilityUrl('/v1/admin/observability/browser-spans'), true)
  assert.equal(isSelfObservabilityUrl('/actuator/health'), true)
  assert.equal(isSelfObservabilityUrl('/v1/admin/traces?tenantId=t1'), true)
  assert.equal(isSelfObservabilityUrl('/v1/admin/traces/0123456789abcdef0123456789abcdef?tenantId=t1'), true)
  assert.equal(isSelfObservabilityUrl('/v1/admin/diagnostics/problems?tenantId=t1'), true)
  assert.equal(isSelfObservabilityUrl('/v1/admin/traces/abc/replay?tenantId=t1'), true)
  assert.equal(isSelfObservabilityUrl('http://localhost:5174/v1/admin/traces/abc/replay?tenantId=t1'), true)
  assert.equal(isSelfObservabilityUrl('/actuator'), true)

  assert.equal(isSelfObservabilityUrl('/v1/admin/traces/abc/diagnosis?tenantId=t1'), false)
  assert.equal(isSelfObservabilityUrl('/v1/admin/tenants'), false)
  assert.ok(BROWSER_OTEL_IGNORE_URLS.length >= 4)
})

test('sanitizeTraceUrl strips query and fragment secrets', () => {
  assert.equal(sanitizeTraceUrl('/v1/admin/usage/t1?apiKey=sk-secret&token=abc#section'), '/v1/admin/usage/t1')
  assert.equal(sanitizeTraceUrl('http://example.com/v1/chat?password=p'), '/v1/chat')
})

test('hrTime conversion and parentSpanId normalization', () => {
  assert.equal(hrTimeToEpochNanos([1, 500]), 1_000_000_500)
  assert.equal(normalizeParentSpanId('0000000000000000'), '')
  assert.equal(normalizeParentSpanId(undefined), '')
  assert.equal(normalizeParentSpanId('0123456789abcdef'), '0123456789abcdef')
})

test('toBackendSpan keeps whitelist fields and exception events, dropping auth/cookies/query/prompts', () => {
  const fakeSpan = {
    name: 'HTTP GET',
    spanContext: () => ({ traceId: 'a'.repeat(32), spanId: '1'.repeat(16), traceFlags: 1 }),
    parentSpanContext: { traceId: 'a'.repeat(32), spanId: '0'.repeat(16), traceFlags: 1 },
    startTime: [1700000000, 100],
    endTime: [1700000001, 200],
    status: { code: 2, message: 'HTTP 500: apiKey=sk-1234567890abcdef failed' },
    attributes: {
      'http.request.method': 'GET',
      'url.full': 'https://host/v1/chat?token=secret',
      'http.target': '/v1/chat?password=p',
      authorization: 'Bearer secret',
      'http.request.header.authorization': 'Bearer secret',
      cookie: 'session=xyz',
      'gen_ai.prompt': 'private prompt text',
      'error.type': 'Error',
    },
    events: [
      { name: 'exception', time: [1700000000, 900], attributes: {
        'exception.type': 'TypeError',
        'exception.message': 'boom token=sk-abcdefghijk',
        'exception.stacktrace': 'stack '.repeat(600),
      } },
    ],
    instrumentationScope: { name: '@opentelemetry/browser-instrumentation', version: '0.14.0' },
  }

  const mapped = toBackendSpan(fakeSpan)

  assert.equal(mapped.traceId, 'a'.repeat(32))
  assert.equal(mapped.spanId, '1'.repeat(16))
  assert.equal(mapped.parentSpanId, '')
  assert.equal(mapped.source, 'browser')
  assert.equal(mapped.status, 'ERROR')
  assert.equal(mapped.instrumentation, '@opentelemetry/browser-instrumentation')
  assert.equal(mapped.startEpochNanos, 1700000000000000100)
  assert.equal(mapped.endEpochNanos, 1700000001000000200)
  assert.ok(!('authorization' in mapped.attributes))
  assert.ok(!('http.request.header.authorization' in mapped.attributes))
  assert.ok(!('cookie' in mapped.attributes))
  assert.ok(!('gen_ai.prompt' in mapped.attributes))
  assert.equal(mapped.attributes['url.full'], undefined)
  assert.equal(mapped.attributes['http.target'], '/v1/chat')
  assert.ok(mapped.statusDescription.length <= 500)
  assert.ok(!mapped.statusDescription.includes('sk-1234567890abcdef'))
  assert.equal(mapped.events.length, 1)
  assert.equal(mapped.events[0].attributes['exception.type'], 'TypeError')
  assert.ok(mapped.events[0].attributes['exception.stacktrace'].length <= 1500)
  assert.ok(!mapped.events[0].attributes['exception.message'].includes('sk-abcdefghijk'))
})
