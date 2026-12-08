<script setup lang="ts">
import { computed, watch } from 'vue'
import { useAdminAudit } from '../composables/useAdminAudit'
import { useApplications } from '../composables/useApplications'
import { formatDateTime } from '../utils/format'
import type { AdminAuditEvent } from '../api/types'

const { items, pending, error, tenantId, action, operator, reload } = useAdminAudit()
const { items: applications } = useApplications()

const outcomeTagType = (outcome: AdminAuditEvent['outcome']): 'success' | 'danger' | 'warning' =>
  outcome === 'SUCCESS' ? 'success' : outcome === 'DENIED' ? 'danger' : 'warning'

const needsTenant = computed(() => !tenantId.value.trim())
const tenantOptions = computed(() => [...new Set(applications.value.map((item) => item.tenantId))])

// 已注册应用的租户是审计查询的默认上下文，避免用户面对空输入框无从下手。
watch(
  applications,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>管理审计</h2>
      <el-button :disabled="needsTenant" @click="reload">刷新</el-button>
    </div>

    <p class="hint">操作追溯只按租户查询，不提供跨租户全量入口。先选租户再查；可按动作与操作者收窄。</p>

    <div class="filters">
      <el-select v-model="tenantId" filterable allow-create clearable class="tenant-select" placeholder="租户 ID（必填）">
        <el-option v-for="tenant in tenantOptions" :key="tenant" :label="tenant" :value="tenant" />
      </el-select>
      <el-input v-model="action" placeholder="按动作过滤" clearable />
      <el-input v-model="operator" placeholder="按操作者过滤" clearable />
    </div>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="needsTenant" description="请输入租户 ID 以查询审计" />
    <el-table v-else :data="items" v-loading="pending" stripe empty-text="该租户暂无审计记录">
      <el-table-column label="时间" min-width="180">
        <template #default="{ row }">{{ formatDateTime(row.at) }}</template>
      </el-table-column>
      <el-table-column prop="action" label="动作" min-width="180" />
      <el-table-column prop="operator" label="操作者" min-width="140" />
      <el-table-column prop="target" label="目标" min-width="180" />
      <el-table-column prop="outcome" label="结果" width="110">
        <template #default="{ row }">
          <el-tag :type="outcomeTagType(row.outcome as AdminAuditEvent['outcome'])">{{ row.outcome }}</el-tag>
        </template>
      </el-table-column>
    </el-table>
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
</style>
