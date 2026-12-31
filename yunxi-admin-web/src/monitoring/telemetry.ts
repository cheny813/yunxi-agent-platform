import type { App } from 'vue'
import { context, propagation, trace, SpanStatusCode } from '@opentelemetry/api'
import { W3CTraceContextPropagator } from '@opentelemetry/core'
import { BatchSpanProcessor, StackContextManager, TracerProvider } from '@opentelemetry/sdk-trace'
import { FetchInstrumentation } from '@opentelemetry/browser-instrumentation/experimental/fetch'
import { JsonTraceExporter } from './JsonTraceExporter'
import { BROWSER_OTEL_IGNORE_URLS, sanitizeTraceUrl } from './spanMapping'

let provider: TracerProvider | null = null
let initialized = false

function safeComponentName(instance: unknown): string {
  if (!instance || typeof instance !== 'object') return 'unknown'
  const proxy = instance as { $options?: { name?: string }; $type?: { __name?: string } }
  return proxy.$options?.name || proxy.$type?.__name || 'unknown'
}

/** 记录一条浏览器异常 span（Vue errorHandler、window.error、unhandledrejection 三处共用，不重复注册）。 */
export function recordBrowserError(spanName: string, error: unknown, extra: Record<string, string> = {}): void {
  if (!provider) return
  const tracer = provider.getTracer('yunxi-admin-web', '0.1.0')
  const err = error instanceof Error ? error : new Error(String(error ?? 'unknown error'))
  const span = tracer.startSpan(spanName)
  span.setAttribute('service.name', 'yunxi-admin-web')
  span.setAttribute('telemetry.source', 'browser-manual-error')
  for (const [key, value] of Object.entries(extra)) {
    span.setAttribute(key.startsWith('vue.') || key === 'component.name' ? key : `ui.${key}`, value.slice(0, 200))
  }
  span.recordException(err)
  span.setStatus({ code: SpanStatusCode.ERROR, message: err.message.slice(0, 500) })
  span.end()
}

/**
 * 初始化管理端浏览器 OTel（可重复调用幂等）。
 * 只使用 FetchInstrumentation 一个自动埋点 + 三处显式异常源，不启用 ErrorsInstrumentation 避免双记。
 */
export function initAdminTelemetry(app: App, tenantHintProvider?: () => string): void {
  if (initialized) return
  if (import.meta.env.VITE_ADMIN_OTEL_ENABLED === 'false') return
  if (typeof window === 'undefined' || typeof window.fetch !== 'function') return
  initialized = true

  const propagator = new W3CTraceContextPropagator()
  context.setGlobalContextManager(new StackContextManager())
  propagation.setGlobalPropagator(propagator)

  const exporter = new JsonTraceExporter(tenantHintProvider)
  provider = new TracerProvider({
    spanProcessors: [
      new BatchSpanProcessor({
        exporter,
        maxExportBatchSize: 20,
        scheduledDelayMillis: 2000,
        exportTimeoutMillis: 10000,
        maxQueueSize: 256,
      }),
    ],
  })
  trace.setGlobalTracerProvider(provider)

  new FetchInstrumentation({
    ignoreUrls: [...BROWSER_OTEL_IGNORE_URLS],
    propagateTraceHeaderCorsUrls: [/^\/(v1|api)\//],
    sanitizeUrl: (url) => sanitizeTraceUrl(url),
  }).enable({ tracerProvider: provider, propagator })

  const previousHandler = app.config.errorHandler
  app.config.errorHandler = (err, instance, info) => {
    recordBrowserError('vue.component.error', err, {
      'component.name': safeComponentName(instance),
      'vue.info': typeof info === 'string' ? info : String(info ?? ''),
    })
    if (previousHandler) {
      previousHandler(err, instance, info)
    } else {
      console.error('[AdminTelemetry] Vue component error:', err, info)
    }
  }

  window.addEventListener('error', (event) => {
    recordBrowserError('window.error', event.error ?? event.message, { sourceFile: event.filename ?? '' })
  })
  window.addEventListener('unhandledrejection', (event) => {
    recordBrowserError('unhandledrejection', event.reason)
  })

  window.addEventListener('pagehide', () => {
    void provider?.forceFlush()
  })
}

/** 测试辅助：重置模块单例状态（不在业务路径调用）。 */
export function resetTelemetryForTests(): void {
  initialized = false
  provider = null
}
