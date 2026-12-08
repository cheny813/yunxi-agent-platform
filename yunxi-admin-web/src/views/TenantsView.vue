<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useTenants } from '../composables/useTenants'
import { useTenantAgents } from '../composables/useTenantAgents'
import type { TenantRecord, TenantStatus } from '../api/types'

const { sorted, pending, error, reload, create, changeStatus } = useTenants()
const { load, agents, pending: agentsPending, error: agentsError } = useTenantAgents()

const hasTenants = computed(() => sorted.value.length > 0)
const dialogVisible = ref(false)
const creating = ref(false)
const form = ref({ tenantId: '', displayName: '' })

const statusTagType = (status: TenantStatus): 'success' | 'warning' | 'info' =>
  status === 'ACTIVE' ? 'success' : status === 'SUSPENDED' ? 'warning' : 'info'

function onExpand(row: TenantRecord, expanded: boolean) {
  if (expanded) load(row.tenantId)
}

async function onCreate() {
  const tenantId = form.value.tenantId.trim()
  if (!tenantId) {
    ElMessage.warning('tenantId 不得为空')
    return
  }
  creating.value = true
  try {
    await create(tenantId, form.value.displayName.trim())
    ElMessage.success('租户已登记')
    dialogVisible.value = false
    form.value = { tenantId: '', displayName: '' }
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    creating.value = false
  }
}

async function onStatus(row: TenantRecord, status: TenantStatus) {
  const labels: Record<TenantStatus, string> = { ACTIVE: '恢复', SUSPENDED: '停用', ARCHIVED: '退役' }
  const label = labels[status]
  const hint = status === 'ACTIVE'
    ? `恢复租户 ${row.tenantId} 后，该租户可重新获得服务。确认恢复?`
    : `${label}租户 ${row.tenantId} 后，该租户下一次请求即被准入闸门拒绝。确认${label}?`
  try {
    await ElMessageBox.confirm(hint, `${label}租户`, { type: 'warning' })
    await changeStatus(row.tenantId, status)
    ElMessage.success(`租户已${label}`)
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>租户管理</h2>
      <div>
        <el-button type="primary" @click="dialogVisible = true">新增租户</el-button>
        <el-button @click="reload">刷新</el-button>
      </div>
    </div>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="!hasTenants && !pending" description="尚无租户" />

    <el-table v-else :data="sorted" v-loading="pending" stripe @expand-change="onExpand">
      <el-table-column type="expand">
        <template #default="{ row }">
          <div class="agent-panel">
            <div class="agent-panel-head">
              <strong>{{ row.tenantId }} 已分配的 Agent</strong>
              <el-button link type="primary" @click="load(row.tenantId)">重新加载</el-button>
            </div>
            <el-alert v-if="agentsError" :title="agentsError" type="error" show-icon />
            <el-table :data="agents" v-loading="agentsPending" size="small" stripe>
              <el-table-column prop="agentId" label="Agent ID" min-width="220" />
              <el-table-column prop="name" label="名称" min-width="160" />
              <el-table-column prop="description" label="描述" min-width="240" />
              <template #empty><span>该租户无已分配 Agent</span></template>
            </el-table>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="tenantId" label="租户 ID" min-width="160" />
      <el-table-column prop="displayName" label="名称" min-width="160" />
      <el-table-column prop="status" label="状态" width="120">
        <template #default="{ row }">
          <el-tag :type="statusTagType(row.status as TenantStatus)">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="updatedAt" label="更新时间" min-width="180" />
      <el-table-column label="操作" min-width="200">
        <template #default="{ row }">
          <el-button
            link type="success"
            :disabled="row.status === 'ACTIVE'"
            @click="onStatus(row, 'ACTIVE')"
          >恢复</el-button>
          <el-button
            link type="warning"
            :disabled="row.status !== 'ACTIVE'"
            @click="onStatus(row, 'SUSPENDED')"
          >停用</el-button>
          <el-button
            link type="danger"
            :disabled="row.status === 'ARCHIVED'"
            @click="onStatus(row, 'ARCHIVED')"
          >退役</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog draggable v-model="dialogVisible" title="新增租户" width="420px">
      <el-form label-width="90px">
        <el-form-item label="租户 ID" required>
          <el-input v-model="form.tenantId" placeholder="tenant-a" />
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="form.displayName" placeholder="留空则使用租户 ID" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="onCreate">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 8px; }
.page-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-head h2 { margin: 0; }
.alert { margin-bottom: 16px; }
.agent-panel { padding: 8px 24px 16px; }
.agent-panel-head { display: flex; align-items: center; gap: 12px; margin-bottom: 8px; }
</style>
