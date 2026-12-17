<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import IdentitySelect from '../components/IdentitySelect.vue'
import type { OrgQuotaConfig, TenantQuotaConfig, UserQuotaConfig } from '../api/types'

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
// 金额接口单位为微元（1e-6 元），表单以元输入，提交/回显时换算。
interface LimitForm {
  dailyRequestLimit: number | null
  concurrentSessionLimit: number | null
  storageBytesLimit: number | null
  dailyTokenLimit: number | null
  dailyCostLimit: number | null
  dailyCostReserve: number | null
}
const MICROS_PER_YUAN = 1_000_000
const toYuan = (micros: number | null | undefined) => (micros == null ? null : micros / MICROS_PER_YUAN)
const toMicros = (yuan: number | null) => (yuan == null ? null : Math.round(yuan * MICROS_PER_YUAN))
const form = reactive<LimitForm>({
  dailyRequestLimit: null,
  concurrentSessionLimit: null,
  storageBytesLimit: null,
  dailyTokenLimit: null,
  dailyCostLimit: null,
  dailyCostReserve: null,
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
    form.dailyCostLimit = toYuan(config.dailyCostLimit)
    form.dailyCostReserve = toYuan(config.dailyCostReserve)
    tenantLoaded.value = true
  } catch (cause) {
    // 404 = 未设置（不限额），表单清空；其余错误提示。
    if (cause instanceof Error && cause.message.startsWith('404')) {
      Object.assign(form, { dailyRequestLimit: null, concurrentSessionLimit: null, storageBytesLimit: null, dailyTokenLimit: null, dailyCostLimit: null, dailyCostReserve: null })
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
    dailyCostLimit: toMicros(form.dailyCostLimit),
    dailyCostReserve: toMicros(form.dailyCostReserve),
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
const userForm = reactive({ userId: '', dailyTokenLimit: null as number | null, dailyCostLimit: null as number | null })
const userFormValid = computed(
  () =>
    !!userForm.userId.trim() &&
    ((userForm.dailyTokenLimit !== null && userForm.dailyTokenLimit > 0) ||
      (userForm.dailyCostLimit !== null && userForm.dailyCostLimit > 0)),
)

function openUserDialog() {
  userForm.userId = ''
  userForm.dailyTokenLimit = null
  userForm.dailyCostLimit = null
  userDialogOpen.value = true
}

async function submitUserQuota() {
  pending.value = true
  try {
    await adminApi.quota.putUserQuota(tenantId.value.trim(), userForm.userId.trim(), {
      dailyTokenLimit: userForm.dailyTokenLimit,
      dailyCostLimit: toMicros(userForm.dailyCostLimit),
    })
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

// ---- 机构聚合配额（该机构下所有用户之和的上限，桶键不含 userId）----
const orgQuotas = ref<readonly OrgQuotaConfig[]>([])
const orgPending = shallowRef(false)

async function loadOrgQuotas() {
  if (!tenantId.value.trim()) return
  orgPending.value = true
  try {
    orgQuotas.value = await adminApi.quota.listOrgQuotas(tenantId.value.trim())
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    orgPending.value = false
  }
}

watch(tenantId, () => void loadOrgQuotas())

const orgDialogOpen = shallowRef(false)
const orgForm = reactive({
  orgId: '',
  dailyRequestLimit: null as number | null,
  dailyTokenLimit: null as number | null,
  dailyCostLimit: null as number | null,
})
const orgFormValid = computed(
  () =>
    !!orgForm.orgId.trim() &&
    (orgForm.dailyRequestLimit !== null || orgForm.dailyTokenLimit !== null || orgForm.dailyCostLimit !== null),
)

function openOrgDialog() {
  orgForm.orgId = ''
  orgForm.dailyRequestLimit = null
  orgForm.dailyTokenLimit = null
  orgForm.dailyCostLimit = null
  orgDialogOpen.value = true
}

async function submitOrgQuota() {
  pending.value = true
  try {
    await adminApi.quota.putOrgQuota(tenantId.value.trim(), orgForm.orgId.trim(), {
      tenantId: tenantId.value.trim(),
      orgId: orgForm.orgId.trim(),
      dailyRequestLimit: orgForm.dailyRequestLimit,
      dailyTokenLimit: orgForm.dailyTokenLimit,
      dailyCostLimit: toMicros(orgForm.dailyCostLimit),
    })
    orgDialogOpen.value = false
    ElMessage.success('机构聚合配额已保存')
    await loadOrgQuotas()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

async function removeOrgQuota(row: OrgQuotaConfig) {
  try {
    await ElMessageBox.confirm(
      `移除机构 ${row.orgId} 的聚合配额后，该机构回到不限额（仍受租户配额约束）。确认移除?`,
      '移除机构配额',
      { type: 'warning' },
    )
    await adminApi.quota.deleteOrgQuota(row.tenantId, row.orgId)
    ElMessage.success('机构配额已移除')
    await loadOrgQuotas()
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
      <el-button :disabled="!tenantId" @click="loadTenantQuota(); loadUserQuotas(); loadOrgQuotas()">刷新</el-button>
    </div>

    <p class="hint">
      配额覆盖的唯一存储是配置中心（跨实例一致），未配置即不限额（fail-open）。租户维度管总量；用户维度在租户配额之外按单个用户再限每日 token / 金额，防止部分用户过度占用租户总量。超限请求返回 429。每日金额为强限额：入口按「单次调用预留金额」预估占用、调用结束按实际用量（价目 × token）结算修正，预留足够即零超支。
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
      <el-form :model="form" label-width="190px" class="quota-form" v-loading="pending">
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
        <el-form-item label="每日金额上限（元）">
          <el-input-number v-model="form.dailyCostLimit" :min="0.01" :precision="2" :controls="false" placeholder="不限额" class="limit-input" />
          <span class="limit-hint">强限额：按实际用量金额封顶，超限即 429</span>
        </el-form-item>
        <el-form-item label="单次调用预留金额（元）">
          <el-input-number v-model="form.dailyCostReserve" :min="0.01" :precision="2" :controls="false" placeholder="默认 1 元" class="limit-input" />
          <span class="limit-hint">按最贵模型 × 最大输出估算；预留 ≥ 实际即零超支</span>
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
        <el-table-column label="每日 token 上限" min-width="150">
          <template #default="{ row }">{{ row.dailyTokenLimit ?? '不限额' }}</template>
        </el-table-column>
        <el-table-column label="每日金额上限（元）" min-width="160">
          <template #default="{ row }">{{ row.dailyCostLimit != null ? toYuan(row.dailyCostLimit) : '不限额' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button link type="danger" @click="removeUserQuota(row)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-dialog draggable v-model="userDialogOpen" title="新增用户限额" width="480px">
        <el-form label-width="160px">
          <el-form-item label="用户 ID" required>
            <IdentitySelect
              v-model="userForm.userId"
              :tenant-id="tenantId"
              kind="user"
              placeholder="选择或输入用户 ID"
              :clearable="false"
            />
          </el-form-item>
          <el-form-item label="每日 token 上限">
            <el-input-number v-model="userForm.dailyTokenLimit" :min="1" :controls="false" class="limit-input" placeholder="不限额" />
          </el-form-item>
          <el-form-item label="每日金额上限（元）">
            <el-input-number v-model="userForm.dailyCostLimit" :min="0.01" :precision="2" :controls="false" class="limit-input" placeholder="不限额" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="userDialogOpen = false">取消</el-button>
          <el-button type="primary" :disabled="!userFormValid" @click="submitUserQuota">确定</el-button>
        </template>
      </el-dialog>

      <div class="section-head">
        <h3 class="section-title">机构聚合配额（{{ tenantId }}）</h3>
        <el-button type="primary" @click="openOrgDialog">新增机构配额</el-button>
      </div>
      <p class="hint org-hint">
        机构配额是「该机构下所有用户之和」的上限（桶键为 tenant + org，不含 userId），与租户/用户级配额取最严格适用值；未配置即不限额。
      </p>
      <el-table :data="orgQuotas" v-loading="orgPending" stripe empty-text="该租户暂无机构聚合配额">
        <el-table-column prop="orgId" label="机构 ID" min-width="180" />
        <el-table-column prop="dailyRequestLimit" label="每日请求数上限" min-width="160">
          <template #default="{ row }">{{ row.dailyRequestLimit ?? '不限额' }}</template>
        </el-table-column>
        <el-table-column prop="dailyTokenLimit" label="每日 token 上限" min-width="160">
          <template #default="{ row }">{{ row.dailyTokenLimit ?? '不限额' }}</template>
        </el-table-column>
        <el-table-column label="每日金额上限（元）" min-width="160">
          <template #default="{ row }">{{ row.dailyCostLimit != null ? toYuan(row.dailyCostLimit) : '不限额' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button link type="danger" @click="removeOrgQuota(row)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-dialog draggable v-model="orgDialogOpen" title="新增机构聚合配额" width="520px">
        <el-form label-width="170px">
          <el-form-item label="机构 ID" required>
            <IdentitySelect
              v-model="orgForm.orgId"
              :tenant-id="tenantId"
              kind="org"
              placeholder="选择或输入机构 ID"
              :clearable="false"
            />
          </el-form-item>
          <el-form-item label="每日请求数上限">
            <el-input-number v-model="orgForm.dailyRequestLimit" :min="1" :controls="false" class="limit-input" placeholder="不限额" />
          </el-form-item>
          <el-form-item label="每日 token 上限">
            <el-input-number v-model="orgForm.dailyTokenLimit" :min="1" :controls="false" class="limit-input" placeholder="不限额" />
          </el-form-item>
          <el-form-item label="每日金额上限（元）">
            <el-input-number v-model="orgForm.dailyCostLimit" :min="0.01" :precision="2" :controls="false" class="limit-input" placeholder="不限额" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="orgDialogOpen = false">取消</el-button>
          <el-button type="primary" :disabled="!orgFormValid" @click="submitOrgQuota">确定</el-button>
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
.org-hint { margin: 4px 0 10px; }
</style>
