<script setup lang="ts">
import { computed } from 'vue'
import { useHealth } from '../composables/useHealth'
import { useSystemOperations } from '../composables/useSystemOperations'

const { response, overall, error, reload: reloadHealth } = useHealth()
const {
  tenantStatusCounts,
  credentialLifecycle,
  tenantsError,
  eventsError,
  reload: reloadOperations,
} = useSystemOperations()

const components = computed(() => {
  const raw = response.value?.components
  if (!raw) return []
  return Object.entries(raw).map(([name, value]) => ({ name, status: value.status }))
})

function reload() {
  reloadHealth()
  reloadOperations()
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>系统状态</h2>
      <el-button @click="reload">刷新</el-button>
    </div>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-descriptions :column="1" border>
      <el-descriptions-item label="总体状态">
        <el-tag :type="overall === 'UP' ? 'success' : 'danger'">{{ overall }}</el-tag>
      </el-descriptions-item>
    </el-descriptions>

    <h3 class="section-title">组件健康</h3>
    <el-table :data="components" stripe>
      <el-table-column prop="name" label="组件" />
      <el-table-column prop="status" label="状态">
        <template #default="{ row }">
          <el-tag :type="row.status === 'UP' ? 'success' : 'danger'">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
    </el-table>

    <h3 class="section-title">租户准入作用面</h3>
    <el-alert v-if="tenantsError" :title="tenantsError" type="error" show-icon class="alert" />
    <el-descriptions :column="3" border>
      <el-descriptions-item label="ACTIVE">{{ tenantStatusCounts.ACTIVE }}</el-descriptions-item>
      <el-descriptions-item label="SUSPENDED">{{ tenantStatusCounts.SUSPENDED }}</el-descriptions-item>
      <el-descriptions-item label="ARCHIVED">{{ tenantStatusCounts.ARCHIVED }}</el-descriptions-item>
    </el-descriptions>

    <h3 class="section-title">凭证生命周期事件（system）</h3>
    <el-alert v-if="eventsError" :title="eventsError" type="error" show-icon class="alert" />
    <el-table :data="credentialLifecycle" stripe>
      <el-table-column prop="at" label="时间" min-width="200" />
      <el-table-column prop="action" label="事件" min-width="220" />
      <el-table-column prop="operator" label="操作者" min-width="120" />
      <el-table-column prop="target" label="对象" min-width="160" />
      <el-table-column label="详情" min-width="240">
        <template #default="{ row }">
          <code>{{ JSON.stringify(row.payload ?? {}) }}</code>
        </template>
      </el-table-column>
      <template #empty><span>暂无凭证生命周期事件</span></template>
    </el-table>
  </div>
</template>

<style scoped>
.page { padding: 8px; }
.page-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-head h2 { margin: 0; }
.section-title { margin: 24px 0 12px; font-size: 15px; }
.alert { margin-bottom: 16px; }
code { font-size: 12px; word-break: break-all; }
</style>
