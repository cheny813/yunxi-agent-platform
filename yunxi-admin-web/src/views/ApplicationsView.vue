<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useApplications } from '../composables/useApplications'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import type { Application } from '../api/types'

const router = useRouter()
const { sorted, pending, error, register, changeStatus } = useApplications()
const { sorted: tenants, reload: reloadTenants } = useTenants()
const dialogOpen = shallowRef(false)
const form = ref({ appId: '', tenantId: '', displayName: '' })

const hasApplications = computed(() => sorted.value.length > 0)

// 对话框打开时加载租户列表，注册只能选择已登记租户（后端会拒绝未登记租户）。
watch(dialogOpen, (open) => {
  if (open) void reloadTenants()
})

async function submit() {
  try {
    await register({
      appId: form.value.appId.trim(),
      tenantId: form.value.tenantId.trim(),
      displayName: form.value.displayName.trim() || undefined,
    })
    dialogOpen.value = false
    form.value = { appId: '', tenantId: '', displayName: '' }
    ElMessage.success('应用已注册')
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

async function onStatus(row: Application, status: string) {
  try {
    await changeStatus(row.appId, status)
    ElMessage.success('状态已更新')
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

function manageCredentials(appId: string) {
  void router.push(`/applications/${encodeURIComponent(appId)}/credentials`)
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>应用管理</h2>
      <el-button type="primary" @click="dialogOpen = true">注册应用</el-button>
    </div>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="!hasApplications && !pending" description="尚无已注册应用">
      <el-button type="primary" @click="dialogOpen = true">注册第一个应用</el-button>
    </el-empty>

    <el-table v-else :data="sorted" v-loading="pending" stripe>
      <el-table-column prop="appId" label="App ID" min-width="140" />
      <el-table-column prop="tenantId" label="租户" min-width="140" />
      <el-table-column prop="displayName" label="名称" min-width="140" />
      <el-table-column prop="status" label="状态" width="120">
        <template #default="{ row }">
          <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'warning'">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="260">
        <template #default="{ row }">
          <el-button link type="primary" @click="manageCredentials(row.appId)">凭证管理</el-button>
          <el-button
            v-if="row.status !== 'ACTIVE'"
            link
            type="success"
            @click="onStatus(row, 'ACTIVE')"
          >恢复</el-button>
          <el-button
            v-if="row.status === 'ACTIVE'"
            link
            type="warning"
            @click="onStatus(row, 'SUSPENDED')"
          >停用</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog draggable v-model="dialogOpen" title="注册应用" width="460px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="App ID" required>
          <el-input v-model="form.appId" placeholder="partner-crm" />
        </el-form-item>
        <el-form-item label="租户" required>
          <TenantSelect
            v-model="form.tenantId"
            :tenants="tenants"
            placeholder="选择已登记租户"
            :clearable="false"
          />
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="form.displayName" placeholder="选填" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!form.appId.trim() || !form.tenantId.trim()" @click="submit">
          确定
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

