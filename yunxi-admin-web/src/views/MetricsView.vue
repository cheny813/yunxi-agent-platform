<script setup lang="ts">
import { computed, onMounted, onUnmounted } from 'vue'
import { useMetrics } from '../composables/useMetrics'
import { formatDateTime } from '../utils/format'

const { snapshot, counters, gauges, pending, error, reload } = useMetrics()

/** 进程内计数器随调用实时累加，页面停留期间每 10 秒自动刷新一次。 */
const REFRESH_INTERVAL_MS = 10_000
let timer: number | undefined

onMounted(() => {
  timer = window.setInterval(() => {
    if (!document.hidden && !pending.value) void reload()
  }, REFRESH_INTERVAL_MS)
})

onUnmounted(() => {
  if (timer !== undefined) window.clearInterval(timer)
})

/** 关键指标：用量、拒绝数、配额触发数（对应设计文档的最小指标集）。 */
const KEY_PATTERNS = [
  /invocations|calls/,
  /denied|rejected|rate_limited|circuit_open/,
  /quota/,
]
const keyMetrics = computed(() =>
  counters.value.filter(([name]) => KEY_PATTERNS.some((re) => re.test(name))).slice(0, 8),
)

/** 计数器按首段分域展示：先看域再细看指标，避免全部指标混在一张表里难以定位问题来源。 */
const DOMAIN_LABELS: Record<string, string> = {
  agent: 'Agent 调用',
  model: '模型调用（含限流 / 熔断）',
  tool: '工具调用（含限流 / 熔断）',
  hitl: '人机确认',
  credential: '应用凭证',
  yunxi: '意图引擎',
}

/** 分组结果：已知域按固定顺序在前，未识别前缀归入「其它」兜底，保证新指标不会丢失。 */
const counterGroups = computed(() => {
  const groups = new Map<string, Array<[string, number]>>()
  for (const entry of counters.value) {
    const domain = entry[0].split('.')[0]
    const label = DOMAIN_LABELS[domain] ?? '其它'
    const list = groups.get(label) ?? []
    list.push(entry)
    groups.set(label, list)
  }
  return [...Object.values(DOMAIN_LABELS), '其它']
    .filter((label) => groups.has(label))
    .map((label) => ({ label, entries: groups.get(label) as Array<[string, number]> }))
})
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>运行指标</h2>
      <div class="head-meta">
        <span v-if="snapshot" class="captured">采集于 {{ formatDateTime(snapshot.capturedAt) }}</span>
        <el-button @click="reload">刷新</el-button>
      </div>
    </div>

    <p class="hint">平台级聚合指标（用量、拒绝数、配额触发数等），不含租户明细。进程内累计、服务重启后归零，页面每 10 秒自动刷新；详细指标可看 `/actuator/metrics`。</p>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <div v-loading="pending">
      <el-empty
        v-if="!counters.length && !gauges.length && !pending"
        description="暂无指标数据：进程重启后归零，发起 Agent 调用后会自动刷新"
      />

      <template v-else>
        <div class="section-title">关键指标</div>
        <el-empty v-if="!keyMetrics.length" description="暂无关键指标" :image-size="60" />
        <div v-else class="key-cards">
          <el-card v-for="[name, value] in keyMetrics" :key="name" shadow="never" class="key-card">
            <div class="key-value">{{ value }}</div>
            <div class="key-name">{{ name }}</div>
          </el-card>
        </div>

        <div class="section-title">全部计数器（{{ counters.length }}，按域分组）</div>
        <el-empty v-if="!counterGroups.length" description="暂无计数器" :image-size="60" />
        <div v-for="group in counterGroups" :key="group.label" class="counter-group">
          <div class="group-title">{{ group.label }}（{{ group.entries.length }}）</div>
          <el-table :data="group.entries" stripe>
            <el-table-column label="指标名" min-width="320">
              <template #default="{ row }">{{ row[0] }}</template>
            </el-table-column>
            <el-table-column label="累计值" min-width="160">
              <template #default="{ row }">{{ row[1] }}</template>
            </el-table-column>
          </el-table>
        </div>

        <div class="section-title">即时指标（gauge，{{ gauges.length }}）</div>
        <p class="hint">即时指标由运行中组件按需记录（当前来源为意图引擎的解析时延）；固定路由的 Agent 不产生此类指标，此处为空不代表故障。</p>
        <el-table v-if="gauges.length" :data="gauges" stripe>
          <el-table-column label="指标名" min-width="320">
            <template #default="{ row }">{{ row[0] }}</template>
          </el-table-column>
          <el-table-column label="当前值" min-width="160">
            <template #default="{ row }">{{ row[1] }}</template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="暂无即时指标" :image-size="60" />
      </template>
    </div>
  </div>
</template>

<style scoped>
.head-meta { display: flex; align-items: center; gap: 12px; }
.captured { color: var(--yunxi-muted); font-size: 12px; }
.counter-group { margin-bottom: 12px; }
.group-title { font-size: 13px; color: var(--yunxi-ink-2); margin-bottom: 6px; }
.key-cards { display: flex; flex-wrap: wrap; gap: 12px; margin-bottom: 8px; }
.key-card { min-width: 160px; }
.key-value { font-size: 22px; font-weight: 600; }
.key-name { color: var(--yunxi-ink-2); font-size: 12px; margin-top: 4px; }
</style>
