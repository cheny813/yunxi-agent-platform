<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'
import { adminApi, ApiError } from '../api/client'
import type { TraceDiagnosisResult, TraceRecord } from '../api/types'
import { formatDateTime } from '../utils/format'

const props = withDefaults(defineProps<{
  traceId: string
  tenantId: string
  autoDiagnose?: boolean
}>(), { autoDiagnose: false })

const router = useRouter()
const detail = shallowRef<TraceRecord | null>(null)
const pending = shallowRef(false)
const selectedSpanId = shallowRef('')
const diagnosis = shallowRef<TraceDiagnosisResult | null>(null)
const diagnosisPending = shallowRef(false)

interface TreeRow {
  span: Record<string, unknown>
  spanId: string
  depth: number
  leftPct: number
  widthPct: number
  durationMs: number
  status: string
  source: string
  name: string
  orphan: boolean
}

const treeRows = computed<TreeRow[]>(() => {
  const spans = detail.value?.spans ?? []
  if (spans.length === 0) return []
  const byId = new Map<string, Record<string, unknown>>()
  for (const span of spans) {
    const id = String(span.spanId ?? '')
    if (id) byId.set(id, span)
  }
  const children = new Map<string, Record<string, unknown>[]>()
  const roots: Record<string, unknown>[] = []
  for (const span of spans) {
    const parentId = String(span.parentSpanId ?? '')
    if (parentId && byId.has(parentId) && parentId !== String(span.spanId ?? '')) {
      const list = children.get(parentId) ?? []
      list.push(span)
      children.set(parentId, list)
    } else {
      roots.push(span)
    }
  }
  const sortByStart = (list: Record<string, unknown>[]) => list.sort((a, b) => startOf(a) - startOf(b))
  sortByStart(roots)
  children.forEach((list) => sortByStart(list))

  let minStart = Number.POSITIVE_INFINITY
  let maxEnd = 0
  for (const span of spans) {
    const s = startOf(span)
    const e = endOf(span)
    if (s > 0) minStart = Math.min(minStart, s)
    if (e > maxEnd) maxEnd = e
  }
  if (!Number.isFinite(minStart) || maxEnd <= minStart) {
    minStart = 0
    maxEnd = 1
  }
  const total = maxEnd - minStart

  const ordered: { span: Record<string, unknown>; depth: number; orphan: boolean }[] = []
  const visited = new Set<string>()
  const visit = (span: Record<string, unknown>, depth: number, orphan: boolean) => {
    const id = String(span.spanId ?? `${ordered.length}`)
    if (visited.has(id)) return
    visited.add(id)
    ordered.push({ span, depth: Math.min(depth, 8), orphan })
    for (const child of children.get(id) ?? []) visit(child, depth + 1, false)
  }
  roots.forEach((root) => visit(root, 0, !!(String(root.parentSpanId ?? ''))))
  for (const span of spans) {
    if (!visited.has(String(span.spanId ?? ''))) visit(span, 0, true)
  }

  return ordered.map(({ span, depth, orphan }) => {
    const s = startOf(span)
    const e = endOf(span)
    const durationMs = Math.max(0, (e - s) / 1_000_000)
    const leftPct = Math.max(0, Math.min(98, ((s - minStart) / total) * 100))
    const widthPct = Math.max(1.2, Math.min(100 - leftPct, ((e - s) / total) * 100))
    const status = String(span.status ?? 'OK')
    const src = String(span.source ?? 'agent')
    const name = String(span.name ?? '')
    return {
      span,
      spanId: String(span.spanId ?? ''),
      depth,
      leftPct,
      widthPct,
      durationMs,
      status: status === 'UNSET' ? 'OK' : status,
      source: sourceLabel(src, name),
      name,
      orphan,
    }
  })
})

function startOf(span: Record<string, unknown>): number {
  return typeof span.startEpochNanos === 'number' ? span.startEpochNanos : Number(span.startEpochNanos ?? 0)
}

function endOf(span: Record<string, unknown>): number {
  return typeof span.endEpochNanos === 'number' ? span.endEpochNanos : Number(span.endEpochNanos ?? 0)
}

function sourceLabel(source: string, name: string): string {
  if (source === 'browser') return '浏览器'
  if (source === 'http') return 'HTTP'
  if (name.startsWith('chat ') || source === 'model-call') return '模型'
  if (name.startsWith('execute_tool')) return '工具'
  return 'Agent'
}

const selectedSpan = computed(() =>
  treeRows.value.find((row) => row.spanId === selectedSpanId.value) ?? treeRows.value[0] ?? null,
)

const selectedEvents = computed(() => {
  const events = selectedSpan.value?.span.events
  return Array.isArray(events) ? (events as Array<Record<string, unknown>>) : []
})

const selectedAttrs = computed(() => {
  const attrs = selectedSpan.value?.span.attributes
  if (!attrs || typeof attrs !== 'object') return []
  return Object.entries(attrs as Record<string, unknown>).slice(0, 40)
})

let detailSeq = 0
let diagSeq = 0

watch([() => props.traceId, () => props.tenantId], async ([traceId, tenantId]) => {
  const seq = ++detailSeq
  diagSeq += 1
  if (!traceId || !tenantId) return
  detail.value = null
  diagnosis.value = null
  selectedSpanId.value = ''
  pending.value = true
  try {
    let loaded: TraceRecord
    try {
      loaded = await adminApi.traces.get(traceId, tenantId)
    } catch (firstCause) {
      if (!(firstCause instanceof ApiError) || firstCause.status !== 404) throw firstCause
      const bootstrap = await adminApi.bootstrapConfig.get()
      const platformTenant = bootstrap.platformTenantId?.trim() ?? ''
      if (!platformTenant || platformTenant === tenantId) throw firstCause
      loaded = await adminApi.traces.get(traceId, platformTenant)
    }
    if (seq !== detailSeq) return
    detail.value = loaded
    const firstError = treeRows.value.find((r) => r.status === 'ERROR')
    if (firstError) selectedSpanId.value = firstError.spanId
    if (props.autoDiagnose) await runDiagnosisFor(traceId, loaded.tenantId, false)
  } catch (cause) {
    if (seq !== detailSeq) return
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    if (seq === detailSeq) pending.value = false
  }
}, { immediate: true })

async function runDiagnosisFor(traceId: string, tenantId: string, forceRefresh: boolean) {
  const seq = ++diagSeq
  diagnosisPending.value = true
  try {
    const result = await adminApi.traces.diagnose(traceId, tenantId, forceRefresh)
    if (seq !== diagSeq) return
    diagnosis.value = result
  } catch (cause) {
    if (seq !== diagSeq) return
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    if (seq === diagSeq) diagnosisPending.value = false
  }
}

async function runDiagnosis(forceRefresh: boolean) {
  const ownerTenant = detail.value?.tenantId || props.tenantId
  if (!props.traceId || !ownerTenant) return
  await runDiagnosisFor(props.traceId, ownerTenant, forceRefresh)
}

function focusSpan(spanId: string) {
  selectedSpanId.value = spanId
}

function evAttr(event: Record<string, unknown>, key: string): string {
  const attrs = event.attributes
  if (!attrs || typeof attrs !== 'object') return ''
  const value = (attrs as Record<string, unknown>)[key]
  return value === undefined || value === null ? '' : String(value)
}

function fallbackText(code: string): string {
  const labels: Record<string, string> = {
    diagnosis_model_not_configured: '未配置诊断模型（yunxi.diagnosis.model-id），当前展示确定性规则诊断结论',
    diagnosis_disabled: 'AI 诊断开关已关闭，当前展示规则诊断结论',
    ai_budget_exceeded: '平台 AI 诊断预算已达上限，当前展示规则诊断结论（不扣客户配额）',
    diagnosis_busy: '当前诊断请求繁忙，已先行返回规则诊断结论',
  }
  return labels[code] ?? (code ? `大模型暂不可用（${code}），已自动降级为规则诊断结论` : '')
}
</script>

<template>
  <div class="trace-panel" v-loading="pending">
    <div v-if="detail" class="meta-line">
      <span>Trace：<code>{{ detail.traceId }}</code></span>
      <span>租户：{{ detail.tenantId }}</span>
      <span>用户：{{ detail.userId || '—' }}</span>
      <span>创建：{{ formatDateTime(detail.createdAt) }}</span>
    </div>

    <div class="section-title">调用瀑布（共 {{ treeRows.length }} 个 Span，点击节点查看详情）</div>
    <div class="waterfall">
      <div
        v-for="row in treeRows"
        :key="row.spanId"
        class="wf-row"
        :class="{ selected: selectedSpan?.spanId === row.spanId, error: row.status === 'ERROR' }"
        @click="selectedSpanId = row.spanId"
      >
        <div class="wf-label" :style="{ paddingLeft: `${row.depth * 14}px` }">
          <el-tag size="small" :type="row.status === 'ERROR' ? 'danger' : 'info'" effect="plain">{{ row.source }}</el-tag>
          <span class="wf-name">{{ row.name }}</span>
          <span v-if="row.orphan" class="orphan-tag">父未收录</span>
        </div>
        <div class="wf-track">
          <div
            class="wf-bar"
            :class="{ error: row.status === 'ERROR' }"
            :style="{ left: `${row.leftPct}%`, width: `${row.widthPct}%` }"
          />
        </div>
        <div class="wf-ms">{{ row.durationMs.toFixed(1) }}ms</div>
      </div>
    </div>

    <div v-if="selectedSpan" class="span-detail">
      <div class="detail-head">
        <strong>{{ selectedSpan.name }}</strong>
        <el-tag size="small" :type="selectedSpan.status === 'ERROR' ? 'danger' : 'success'">{{ selectedSpan.status }}</el-tag>
        <span class="muted">spanId: {{ selectedSpan.spanId }}</span>
      </div>
      <p v-if="selectedSpan.span.statusDescription" class="status-desc">{{ selectedSpan.span.statusDescription }}</p>
      <div v-if="selectedEvents.length" class="events-box">
        <div class="mini-title">异常与事件</div>
        <div v-for="(ev, idx) in selectedEvents" :key="idx" class="event-item">
          <div v-if="evAttr(ev, 'exception.type')" class="exc-type">{{ evAttr(ev, 'exception.type') }}：{{ evAttr(ev, 'exception.message') }}</div>
          <pre v-if="evAttr(ev, 'exception.stacktrace')" class="stack">{{ evAttr(ev, 'exception.stacktrace') }}</pre>
        </div>
      </div>
      <el-collapse v-if="selectedAttrs.length" class="attr-collapse">
        <el-collapse-item :title="`脱敏属性（${selectedAttrs.length}）`" name="attrs">
          <div v-for="[k, v] in selectedAttrs" :key="k" class="attr-line">
            <span class="attr-key">{{ k }}</span>：{{ String(v) }}
          </div>
        </el-collapse-item>
      </el-collapse>
    </div>

    <div class="diag-block">
      <div class="section-head">
        <div class="section-title">AI 智能诊断</div>
        <div class="diag-actions">
          <el-button size="small" type="primary" :loading="diagnosisPending" @click="runDiagnosis(false)">
            AI 诊断
          </el-button>
          <el-button v-if="diagnosis" size="small" :loading="diagnosisPending" @click="runDiagnosis(true)">
            重新诊断
          </el-button>
        </div>
      </div>

      <el-alert
        v-if="diagnosis && diagnosis.mode === 'RULE_ONLY' && diagnosis.fallbackReason"
        :title="fallbackText(diagnosis.fallbackReason)"
        type="warning"
        :closable="false"
        show-icon
        class="diag-alert"
      />

      <div v-if="diagnosis" class="diag-card">
        <div class="diag-tags">
          <el-tag :type="diagnosis.mode === 'LLM_ASSISTED' ? 'success' : 'info'" size="small">
            {{ diagnosis.mode === 'LLM_ASSISTED' ? '大模型辅助' : '规则诊断' }}
          </el-tag>
          <el-tag type="warning" size="small" effect="plain">位置：{{ diagnosis.problemLocation }}</el-tag>
          <span class="muted">置信度 {{ Math.round(diagnosis.confidence * 100) }}% · {{ diagnosis.cached ? '缓存结果' : '最新生成' }}</span>
        </div>
        <h4 class="diag-summary">{{ diagnosis.summary }}</h4>
        <p class="diag-root"><strong>根因分析：</strong>{{ diagnosis.rootCause }}</p>

        <div v-if="diagnosis.ruleFindings.length" class="rule-list">
          <div class="mini-title">已确认规则事实</div>
          <div v-for="rule in diagnosis.ruleFindings" :key="rule.code" class="rule-item">
            <span>{{ rule.finding }}</span>
            <el-button
              v-for="sid in rule.evidenceSpanIds.slice(0, 3)"
              :key="sid"
              link
              size="small"
              type="primary"
              @click="focusSpan(sid)"
            >
              节点 {{ sid.slice(0, 6) }}
            </el-button>
          </div>
        </div>

        <div v-if="diagnosis.solutions.length" class="solutions">
          <div class="mini-title">建议解决方案（只读建议，不会自动改配置）</div>
          <div v-for="(sol, idx) in diagnosis.solutions" :key="idx" class="solution-card">
            <div class="sol-head">
              <strong>{{ sol.title }}</strong>
              <el-tag size="small" effect="plain">风险：{{ sol.riskLevel }}</el-tag>
              <el-button v-if="sol.targetRoute" size="small" type="primary" link @click="router.push(sol.targetRoute)">
                前往处理 →
              </el-button>
            </div>
            <p v-if="sol.detail" class="sol-detail">{{ sol.detail }}</p>
            <ol v-if="sol.steps.length" class="sol-steps">
              <li v-for="(step, sIdx) in sol.steps" :key="sIdx">{{ step }}</li>
            </ol>
          </div>
        </div>

        <div v-if="diagnosis.mode === 'LLM_ASSISTED'" class="usage-line">
          本次诊断模型 {{ diagnosis.modelId }} · 消耗 {{ diagnosis.inputTokens }} + {{ diagnosis.outputTokens }} tokens ·
          成本约 ¥{{ (diagnosis.costMicros / 1_000_000).toFixed(6) }}（记入平台自耗，不进客户账单）
        </div>
      </div>
      <p v-else class="muted empty-diag">点击「AI 诊断」生成问题定位、根因与解决方案；大模型不可用时自动降级为规则诊断。</p>
    </div>
  </div>
</template>

<style scoped>
.trace-panel { font-size: 13px; }
.meta-line { display: flex; flex-wrap: wrap; gap: 18px; margin-bottom: 12px; color: var(--yunxi-ink-2, #475569); }
.section-title { font-weight: 600; margin-bottom: 8px; color: var(--yunxi-text, #1e293b); }
.waterfall { border: 1px solid var(--yunxi-border, #e2e8f0); border-radius: 8px; max-height: 320px; overflow: auto; margin-bottom: 12px; }
.wf-row { display: grid; grid-template-columns: 320px 1fr 86px; align-items: center; padding: 5px 10px; border-bottom: 1px solid var(--yunxi-border-light, #f1f5f9); cursor: pointer; gap: 8px; }
.wf-row:hover { background: var(--yunxi-surface-2, #f8fafc); }
.wf-row.selected { background: #eff6ff; }
.wf-row.error { background: #fef2f2; }
.wf-row.error.selected { background: #fee2e2; }
.wf-label { display: flex; align-items: center; gap: 6px; min-width: 0; }
.wf-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.orphan-tag { font-size: 11px; color: #d97706; }
.wf-track { position: relative; height: 16px; background: var(--yunxi-surface-2, #f1f5f9); border-radius: 4px; }
.wf-bar { position: absolute; top: 2px; height: 12px; background: #3b82f6; border-radius: 3px; }
.wf-bar.error { background: #dc2626; }
.wf-ms { text-align: right; font-variant-numeric: tabular-nums; color: var(--yunxi-ink-2, #64748b); }
.span-detail { padding: 10px 12px; border-radius: 8px; background: var(--yunxi-surface-2, #f8fafc); margin-bottom: 16px; }
.detail-head { display: flex; align-items: center; gap: 10px; }
.muted { color: var(--yunxi-ink-2, #64748b); font-size: 12px; }
.status-desc { color: #b91c1c; margin: 6px 0; word-break: break-word; }
.mini-title { font-weight: 600; margin: 6px 0; font-size: 12px; }
.exc-type { color: #b91c1c; font-weight: 500; }
.stack { max-height: 150px; overflow: auto; background: #0f172a; color: #e2e8f0; padding: 8px; border-radius: 6px; font-size: 11px; }
.attr-line { font-size: 12px; padding: 2px 0; word-break: break-all; }
.attr-key { font-weight: 600; }
.section-head { display: flex; justify-content: space-between; align-items: center; }
.diag-card { border: 1px solid var(--yunxi-border, #e2e8f0); border-radius: 8px; padding: 12px; }
.diag-alert { margin-bottom: 10px; }
.diag-tags { display: flex; align-items: center; gap: 8px; }
.diag-summary { margin: 8px 0 4px; font-size: 15px; }
.diag-root { margin: 4px 0 10px; line-height: 1.6; word-break: break-word; }
.rule-item { font-size: 12px; padding: 2px 0; }
.solution-card { border: 1px solid var(--yunxi-border, #e2e8f0); border-radius: 6px; padding: 8px 10px; margin-top: 6px; }
.sol-head { display: flex; align-items: center; gap: 8px; }
.sol-detail { margin: 4px 0; color: var(--yunxi-ink-2, #475569); }
.sol-steps { margin: 4px 0 0 18px; padding: 0; }
.usage-line { margin-top: 10px; font-size: 12px; color: var(--yunxi-ink-2, #64748b); }
.empty-diag { margin: 6px 0 0; }
</style>
