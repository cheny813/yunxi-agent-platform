<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useTraces } from '../composables/useTraces'
import { useApplications } from '../composables/useApplications'
import { formatDateTime } from '../utils/format'
import type { TraceRecord } from '../api/types'

const { items, pending, error, tenantId, userId, sessionId, reload, loadDetail } = useTraces()
const { items: applications } = useApplications()

const detailOpen = shallowRef(false)
const detail = shallowRef<TraceRecord | null>(null)
const detailPending = shallowRef(false)

const needsTenant = computed(() => !tenantId.value.trim())
const tenantOptions = computed(() => [...new Set(applications.value.map((item) => item.tenantId))])

// 已注册应用的租户是轨迹查询的默认上下文，避免用户面对空输入框无从下手。
watch(
  applications,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

async function openDetail(traceId: string) {
  detailPending.value = true
  detailOpen.value = true
  try {
    detail.value = await loadDetail(traceId)
  } catch (cause) {
    detailOpen.value = false
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    detailPending.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>轨迹查询</h2>
      <el-button :disabled="needsTenant" @click="reload">刷新</el-button>
    </div>

    <p class="hint">轨迹只按租户查询，单条读取也校验归属。典型用法：先选租户，再按用户或会话缩小范围，点击行查看 spans 详情。</p>

    <div class="filters">
      <el-select v-model="tenantId" filterable allow-create clearable class="tenant-select" placeholder="租户 ID（必填）">
        <el-option v-for="tenant in tenantOptions" :key="tenant" :label="tenant" :value="tenant" />
      </el-select>
      <el-input v-model="userId" placeholder="按用户过滤" clearable />
      <el-input v-model="sessionId" placeholder="按会话过滤" clearable />
    </div>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="needsTenant" description="请输入租户 ID 以查询轨迹" />
    <el-table v-else :data="items" v-loading="pending" stripe empty-text="该租户暂无轨迹" @row-click="openDetail($event.traceId)">
      <el-table-column prop="traceId" label="Trace ID" min-width="200" />
      <el-table-column prop="userId" label="用户" min-width="140" />
      <el-table-column prop="sessionId" label="会话" min-width="160" />
      <el-table-column label="创建时间" min-width="180">
        <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="Spans" width="90">
        <template #default="{ row }">{{ row.spans?.length ?? 0 }}</template>
      </el-table-column>
    </el-table>

    <el-dialog draggable v-model="detailOpen" :title="`轨迹详情 · ${detail?.traceId ?? ''}`" width="760px">
      <el-descriptions v-if="detail" :column="2" border class="detail-desc">
        <el-descriptions-item label="租户">{{ detail.tenantId }}</el-descriptions-item>
        <el-descriptions-item label="用户">{{ detail.userId }}</el-descriptions-item>
        <el-descriptions-item label="会话">{{ detail.sessionId }}</el-descriptions-item>
        <el-descriptions-item label="创建时间">{{ formatDateTime(detail.createdAt) }}</el-descriptions-item>
      </el-descriptions>
      <div class="spans-title">Spans（结构化字段）</div>
      <pre class="spans" v-loading="detailPending">{{ detail ? JSON.stringify(detail.spans, null, 2) : '' }}</pre>
      <template #footer>
        <el-button @click="detailOpen = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 8px; }
.page-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.page-head h2 { margin: 0; }
.hint { color: #606266; font-size: 13px; margin: 0 0 12px; }
.filters { display: flex; gap: 12px; margin-bottom: 16px; max-width: 760px; }
.tenant-select { width: 260px; }
.alert { margin-bottom: 16px; }
.detail-desc { margin-bottom: 16px; }
.spans-title { font-weight: 600; margin-bottom: 8px; }
.spans { background: #f5f7fa; padding: 12px; border-radius: 4px; max-height: 360px; overflow: auto; font-size: 12px; }
</style>
