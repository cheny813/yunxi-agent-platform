import { ExportResultCode } from '@opentelemetry/core'
import type { ExportResult } from '@opentelemetry/core'
import type { SpanExporter, ReadableSpan } from '@opentelemetry/sdk-trace'
import { authorizationHeader } from '../composables/useAdminSession'
import { toBackendSpan, type BackendSpanPayload } from './spanMapping'

/**
 * 浏览器 span JSON 导出器：批量 POST 到同源已认证的管理端接口。
 * 导出失败只回调 OTel 结果对象，绝不抛异常影响业务请求。
 */
export class JsonTraceExporter implements SpanExporter {
  private readonly endpoint = '/v1/admin/observability/browser-spans'
  private readonly tenantHintProvider: () => string

  constructor(tenantHintProvider: () => string = () => '') {
    this.tenantHintProvider = tenantHintProvider
  }

  export(spans: readonly ReadableSpan[], resultCallback: (result: ExportResult) => void): void {
    void this.send(spans, resultCallback)
  }

  private async send(
    spans: readonly ReadableSpan[],
    resultCallback: (result: ExportResult) => void,
  ): Promise<void> {
    if (spans.length === 0) {
      resultCallback({ code: ExportResultCode.SUCCESS })
      return
    }
    try {
      const payloads: BackendSpanPayload[] = spans.map((span) =>
        toBackendSpan(span),
      )
      const headers: Record<string, string> = { 'Content-Type': 'application/json' }
      const auth = authorizationHeader()
      if (auth) headers.Authorization = auth
      const response = await fetch(this.endpoint, {
        method: 'POST',
        credentials: 'same-origin',
        headers,
        body: JSON.stringify({
          tenantId: this.tenantHintProvider().trim(),
          spans: payloads,
        }),
      })
      if (!response.ok) {
        resultCallback({ code: ExportResultCode.FAILED, error: new Error(`HTTP ${response.status}`) })
        return
      }
      resultCallback({ code: ExportResultCode.SUCCESS })
    } catch (cause) {
      resultCallback({
        code: ExportResultCode.FAILED,
        error: cause instanceof Error ? cause : new Error(String(cause)),
      })
    }
  }

  shutdown(): Promise<void> {
    return Promise.resolve()
  }
}
