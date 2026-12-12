<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import type { TenantQuotaConfig, UserQuotaConfig } from '../api/types'

const { sorted: tenants } = useTenants()
const tenantId = ref('')
watch(
  tenants,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

// ---- 租户配额表单（null = 不限额；空输入框提交为 null）----
interface LimitForm {
  dailyRequestLimit: number | null
  concurrentSessionLimit: number | null
  storageBytesLimit: number | null
  dailyTokenLimit: number | null
}
const form = reactive<LimitForm>({
  dailyRequestLimit: null,
  concurrentSessionLimit: null,
  storageBytesLimit: null,
  dailyTokenLimit: null,
})
const tenantLoaded = shallowRef(false)
const pending = shallowRef(false)

async function loadTenantQuota() {
  if (!tenantId.value.trim()) return
  pending.value = true
  try {
    const config = await adminApi.quota.getTenantQuota(tenantId.value.trim())
    form.dailyRequestLimit = config.dailyRequestLimit ?? null
    form.concurrentSessionLimit = config.concurrentSessionLimit ?? null
    form.storageBytesLimit = config.storageBytesLimit ?? null
    form.dailyTokenLimit = config.dailyTokenLimit ?? null
    tenantLoaded.value = true
  } catch (cause) {
    // 404 = 未设置（不限额），表单清空；其余错误提示。
    if (cause instanceof Error && cause.message.startsWith('404')) {
      Object.assign(form, { dailyRequestLimit: null, concurrentSessionLimit: null, storageBytesLimit: null, dailyTokenLimit: null })
      tenantLoaded.value = true
    } else {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  } finally {
    pending.value = false
  }
}

watch(tenantId, () => {
  tenantLoaded.value = false
  void loadTenantQuota()
})

const formValid = computed(() =>
  Object.values(form).some((value) => value !== null && value > 0),
)

function numericPayload(): TenantQuotaConfig {
  return {
    tenantId: tenantId.value.trim(),
    dailyRequestLimit: form.dailyRequestLimit,
    concurrentSessionLimit: form.concurrentSessionLimit,
    storageBytesLimit: form.storageBytesLimit,
    dailyTokenLimit: form.dailyTokenLimit,
  }
}

async function saveTenantQuota() {
  pending.value = true
  try {
    await adminApi.quota.putTenantQuota(tenantId.value.trim(), numericPayload())
    ElMessage.success('租户配额已保存')
    await loadTenantQuota()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

async function clearTenantQuota() {
  try {
    await ElMessageBox.confirm(
      `移除租户 ${tenantId.value} 的全部配额覆盖后，该租户回到不限额（fail-open）。确认移除?`,
      '清除租户配额',
      { type: 'warning' },
    )
  } catch {
    return
  }
  pending.value = true
  try {
    await adminApi.quota.deleteTenantQuota(tenantId.value.trim())
    ElMessage.success('租户配额已清除')
    await loadTenantQuota()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

// ---- 用户级每日 token 限额 ----
const userQuotas = ref<readonly UserQuotaConfig[]>([])
const userPending = shallowRef(false)

async function loadUserQuotas() {
  if (!tenantId.value.trim()) return
  userPending.value = true
  try {
    userQuotas.value = await adminApi.quota.listUserQuotas(tenantId.value.trim())
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    userPending.value = false
  }
}

watch(tenantId, () => void loadUserQuotas())

const userDialogOpen = shallowRef(false)
const userForm = reactive({ userId: '', dailyTokenLimit: null as number | null })
const userFormValid = computed(() => !!userForm.userId.trim() && userForm.dailyTokenLimit !== null && userForm.dailyTokenLimit > 0)

function openUserDialog() {
  userForm.userId = ''
  userForm.dailyTokenLimit = null
  userDialogOpen.value = true
}

async function submitUserQuota() {
  pending.value = true
  try {
    await adminApi.quota.putUserQuota(tenantId.value.trim(), userForm.userId.trim(), userForm.dailyTokenLimit!)
    userDialogOpen.value = false
    ElMessage.success('用户限额已保存')
    await loadUserQuotas()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

async function removeUserQuota(row: UserQuotaConfig) {
  try {
    await ElMessageBox.confirm(
      `移除用户 ${row.userId} 的每日 token 限额后，该用户回到不限额（仍受租户配额约束）。确认移除?`,
      '移除用户限额',
      { type: 'warning' },
    )
    await adminApi.quota.deleteUserQuota(row.tenantId, row.userId)
    ElMessage.success('用户限额已移除')
    await loadUserQuotas()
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
      <h2>配额管理</h2>
      <el-button :disabled="!tenantId" @click="loadTenantQuota(); loadUserQuotas()">刷新</el-button>
    </div>

    <p class="hint">
      配额覆盖的唯一存储是配置中心（跨实例一致），未配置即不限额（fail-open）。租户维度管总量；用户维度在租户配额之外按单个用户再限每日 token，防止部分用户过度占用租户总量。超限请求返回 429。
    </p>

    <div class="filters">
      <TenantSelect
        v-model="tenantId"
        :tenants="tenants"
        class="tenant-select"
        placeholder="租户（必填）"
        :clearable="false"
      />
    </div>

    <template v-if="tenantId">
      <h3 class="section-title">租户配额</h3>
      <el-form :model="form" label-width="150px" class="quota-form" v-loading="pending">
        <el-form-item label="每日请求数上限">
          <el-input-number v-model="form.dailyRequestLimit" :min="1" :controls="false" placeholder="不限额" class="limit-input" />
          <span class="limit-hint">24h 滚动窗口内的 Agent 调用次数</span>
        </el-form-item>
        <el-form-item label="并发会话数上限">
          <el-input-number v-model="form.concurrentSessionLimit" :min="1" :controls="false" placeholder="不限额" class="limit-input" />
          <span class="limit-hint">同时进行的 Agent 调用数</span>
        </el-form-item>
        <el-form-item label="存储软告警阈值">
          <el-input-number v-model="form.storageBytesLimit" :min="1" :controls="false" placeholder="不限额" class="limit-input" />
          <span class="limit-hint">按写入次数近似计数，仅告警不阻断</span>
        </el-form-item>
        <el-form-item label="每日 token 上限">
          <el-input-number v-model="form.dailyTokenLimit" :min="1" :controls="false" placeholder="不限额" class="limit-input" />
          <span class="limit-hint">模型调用 input+output 累计（provider 报告口径）</span>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="!formValid" :loading="pending" @click="saveTenantQuota">保存</el-button>
          <el-button :loading="pending" @click="clearTenantQuota">清除（回到不限额）</el-button>
        </el-form-item>
      </el-form>

      <div class="section-head">
        <h3 class="section-title">用户限额（{{ tenantId }}）</h3>
        <el-button type="primary" @click="openUserDialog">新增用户限额</el-button>
      </div>
      <el-table :data="userQuotas" v-loading="userPending" stripe empty-text="该租户暂无用户级限额">
        <el-table-column prop="userId" label="用户" min-width="180" />
        <el-table-column prop="dailyTokenLimit" label="每日 token 上限" min-width="160" />
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button link type="danger" @click="removeUserQuota(row)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-dialog draggable v-model="userDialogOpen" title="新增用户限额" width="480px">
        <el-form label-width="140px">
          <el-form-item label="用户 ID" required>
            <el-input v-model="userForm.userId" placeholder="平台统一用户标识（统一身份）" />
          </el-form-item>
          <el-form-item label="每日 token 上限" required>
            <el-input-number v-model="userForm.dailyTokenLimit" :min="1" :controls="false" class="limit-input" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="userDialogOpen = false">取消</el-button>
          <el-button type="primary" :disabled="!userFormValid" @click="submitUserQuota">确定</el-button>
        </template>
      </el-dialog>
    </template>
    <el-empty v-else description="请选择租户以管理配额" />
  </div>
</template>

<style scoped>
.section-head { display: flex; justify-content: space-between; align-items: center; margin-top: 8px; }
.section-head .section-title { margin: 0; }
.quota-form { max-width: 640px; }
.limit-input { width: 200px; }
.limit-hint { color: var(--yunxi-muted); font-size: 12px; margin-left: 12px; }
</style>
