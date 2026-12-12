<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useScheduledRuns, PAGE_SIZE } from '../composables/useScheduledRuns'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import { formatDateTime } from '../utils/format'
import type { ScheduledRunRecord, ScheduledRunStatus } from '../api/types'

const { page, pending, error, tenantId, agentId, status, offset, reload } = useScheduledRuns()
const { sorted: tenants } = useTenants()

const statusOptions: ScheduledRunStatus[] = [
  'OK',
  'BUSY',
  'NO_AGENT',
  'REJECTED',
  'OVERLOAD',
  'EXECUTION_ERROR',
  'STATE_CONFLICT',
]

const statusTagType = (value: ScheduledRunStatus): 'success' | 'danger' | 'warning' | 'info' =>
  value === 'OK'
    ? 'success'
    : value === 'EXECUTION_ERROR' || value === 'NO_AGENT' || value === 'STATE_CONFLICT'
      ? 'danger'
      : value === 'BUSY' || value === 'OVERLOAD' || value === 'REJECTED'
        ? 'warning'
        : 'info'

const needsTenant = computed(() => !tenantId.value.trim())
const currentPage = computed(() => Math.floor(offset.value / PAGE_SIZE) + 1)
const hasPrev = computed(() => offset.value > 0)
const hasNext = computed(() => offset.value + PAGE_SIZE < page.value.total)

// 已登记租户是查询的默认上下文，避免用户面对空输入框无从下手。
watch(
  tenants,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

function goto(target: number) {
  offset.value = Math.max(0, target) * PAGE_SIZE
  void reload()
}

const detail = ref<ScheduledRunRecord | null>(null)
const detailVisible = ref(false)

function showDetail(row: ScheduledRunRecord) {
  detail.value = row
  detailVisible.value = true
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>调度执行记录</h2>
      <el-button :disabled="needsTenant" @click="reload">刷新</el-button>
    </div>

    <p class="hint">
      日报等调度任务每次触发的终态记录，只按租户查询，不提供跨租户全量入口。统计为当前页范围内的成功 / 失败计数。
    </p>

    <div class="filters">
      <TenantSelect v-model="tenantId" :tenants="tenants" class="tenant-select" placeholder="租户（必填）" />
      <el-input v-model="agentId" placeholder="按 agentId 过滤" clearable class="agent-input" />
      <el-select v-model="status" clearable placeholder="按状态过滤" class="status-select">
        <el-option v-for="item in statusOptions" :key="item" :label="item" :value="item" />
      </el-select>
    </div>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="needsTenant" description="请选择租户以查询调度执行记录" />
    <template v-else>
      <div class="summary">
        <el-tag type="info" effect="plain">本页 {{ page.total }} 条</el-tag>
        <el-tag type="success" effect="plain">成功 {{ page.ok }}</el-tag>
        <el-tag type="danger" effect="plain">失败 {{ page.failed }}</el-tag>
      </div>
      <el-table :data="page.runs" v-loading="pending" stripe empty-text="该租户暂无调度执行记录">
        <el-table-column label="开始时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.startedAt) }}</template>
        </el-table-column>
        <el-table-column label="结束时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.finishedAt) }}</template>
        </el-table-column>
        <el-table-column prop="agentId" label="Agent" min-width="200" show-overflow-tooltip />
        <el-table-column prop="userId" label="触发身份" min-width="120" show-overflow-tooltip />
        <el-table-column label="状态" width="150">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status as ScheduledRunStatus)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="errorCode" label="错误码" min-width="110" show-overflow-tooltip>
          <template #default="{ row }">{{ row.errorCode || '-' }}</template>
        </el-table-column>
        <el-table-column prop="description" label="结果描述" min-width="180" show-overflow-tooltip />
        <el-table-column label="" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="showDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-button :disabled="!hasPrev" @click="goto(currentPage - 2)">上一页</el-button>
        <span class="pager-label">第 {{ currentPage }} 页（每页 {{ PAGE_SIZE }} 条）</span>
        <el-button :disabled="!hasNext" @click="goto(currentPage)">下一页</el-button>
      </div>
    </template>

    <el-dialog v-model="detailVisible" title="调度执行详情" width="640px">
      <el-descriptions v-if="detail" :column="1" border>
        <el-descriptions-item label="Agent">{{ detail.agentId }}</el-descriptions-item>
        <el-descriptions-item label="租户">{{ detail.tenantId }}</el-descriptions-item>
        <el-descriptions-item label="触发身份">{{ detail.userId }}</el-descriptions-item>
        <el-descriptions-item label="会话">{{ detail.sessionId }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ detail.status }}</el-descriptions-item>
        <el-descriptions-item label="错误码">{{ detail.errorCode || '-' }}</el-descriptions-item>
        <el-descriptions-item label="结果描述">{{ detail.description }}</el-descriptions-item>
        <el-descriptions-item label="开始时间">{{ formatDateTime(detail.startedAt) }}</el-descriptions-item>
        <el-descriptions-item label="结束时间">{{ formatDateTime(detail.finishedAt) }}</el-descriptions-item>
        <el-descriptions-item label="Agent 回复">
          <span class="reply-text">{{ detail.text || '-' }}</span>
        </el-descriptions-item>
      </el-descriptions>
    </el-dialog>
  </div>
</template>

<style scoped>
.summary { display: flex; gap: 8px; margin-bottom: 12px; }
.pager { display: flex; align-items: center; gap: 12px; margin-top: 14px; }
.pager-label { color: var(--yunxi-ink-2); font-size: 13px; }
.reply-text { white-space: pre-wrap; word-break: break-word; }
</style>
