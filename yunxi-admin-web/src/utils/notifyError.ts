import { h } from 'vue'
import { ElButton, ElNotification } from 'element-plus'
import { router } from '../router'
import { ApiError } from '../api/client'

/** 带链路直达动作的错误通知：有 traceId 时展示「查看链路 / AI 诊断」按钮，跳转轨迹页自动打开详情。 */
export function notifyApiError(cause: unknown, options?: { tenantId?: string }): void {
  const message = cause instanceof Error ? cause.message : String(cause)
  const traceId = cause instanceof ApiError ? cause.traceId : null
  const title = cause instanceof ApiError ? `请求失败（HTTP ${cause.status}）` : '操作失败'
  const tenantId = options?.tenantId ?? ''

  if (!traceId) {
    ElNotification({ title, message, type: 'error', duration: 6000 })
    return
  }

  const openTrace = (diagnose: boolean) => {
    notification.close()
    void router.push({
      path: '/traces',
      query: { ...(tenantId ? { tenantId } : {}), traceId, ...(diagnose ? { diagnose: '1' } : {}) },
    })
  }

  const notification = ElNotification({
    title: `${title} · Trace ${traceId.slice(0, 12)}…`,
    message: h('div', null, [
      h('div', { style: 'margin-bottom:8px;word-break:break-word;font-size:12px' }, message.slice(0, 300)),
      h('div', { style: 'display:flex;gap:8px' }, [
        h(ElButton, { size: 'small', link: true, type: 'primary', onClick: () => openTrace(false) }, () => '查看链路'),
        h(ElButton, { size: 'small', link: true, type: 'warning', onClick: () => openTrace(true) }, () => 'AI 诊断'),
      ]),
    ]),
    type: 'error',
    duration: 12000,
  })
}
