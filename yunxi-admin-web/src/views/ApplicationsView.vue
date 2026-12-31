<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useApplications } from '../composables/useApplications'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import type { Application, ApplicationRegistrationRequest } from '../api/types'

const router = useRouter()
const { sorted, pending, error, register, changeStatus, reload: reloadApplications } = useApplications()
const { sorted: tenants, reload: reloadTenants } = useTenants()
const activeTab = ref('applications')
const requests = ref<ApplicationRegistrationRequest[]>([])
const requestsPending = ref(false)
const dialogOpen = shallowRef(false)
const form = ref({ appId: '', tenantId: '', displayName: '' })

const approveOpen = shallowRef(false)
const approveTarget = shallowRef<ApplicationRegistrationRequest | null>(null)
const approveForm = ref({
  tenantId: '',
  newTenant: false,
  newTenantId: '',
  newTenantDisplayName: '',
  endUserAssertionEnabled: false,
})

const rejectOpen = shallowRef(false)
const rejectTarget = shallowRef<ApplicationRegistrationRequest | null>(null)
const rejectReason = ref('')

const claimTokenDialog = shallowRef(false)
const claimToken = ref('')
const claimTokenTarget = ref('')

const pendingCount = computed(() => requests.value.filter((r) => r.status === 'PENDING').length)
const hasApplications = computed(() => sorted.value.length > 0)

async function loadRequests() {
  requestsPending.value = true
  try {
    requests.value = await adminApi.applicationRequests.list()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    requestsPending.value = false
  }
}

onMounted(() => {
  void loadRequests()
})

watch(dialogOpen, (open) => {
  if (open) void reloadTenants()
})

watch(activeTab, (tab) => {
  if (tab === 'requests') {
    void loadRequests()
    void reloadTenants()
  }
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

function openApprove(row: ApplicationRegistrationRequest) {
  approveTarget.value = row
  approveForm.value = {
    tenantId: tenants.value[0]?.tenantId ?? '',
    newTenant: false,
    newTenantId: '',
    newTenantDisplayName: '',
    endUserAssertionEnabled: false,
  }
  approveOpen.value = true
}

function showClaimTokenOnce(target: string, token: string) {
  claimTokenTarget.value = target
  claimToken.value = token
  claimTokenDialog.value = true
}

async function copyClaimToken() {
  try {
    await navigator.clipboard.writeText(claimToken.value)
    ElMessage.success('已复制，请通过安全渠道交付接入方')
  } catch {
    ElMessage.warning('复制失败，请手动选中复制')
  }
}

async function submitApprove() {
  const target = approveTarget.value
  if (!target) return
  const formValue = approveForm.value
  if (formValue.newTenant && (!formValue.newTenantId.trim() || !formValue.newTenantDisplayName.trim())) {
    ElMessage.warning('请填写新租户 ID 与展示名')
    return
  }
  if (!formValue.newTenant && !formValue.tenantId) {
    ElMessage.warning('请选择归属租户')
    return
  }
  try {
    const result = await adminApi.applicationRequests.approve(target.requestId, {
      tenantId: formValue.newTenant ? formValue.newTenantId.trim() : formValue.tenantId,
      ...(formValue.newTenant ? { newTenantDisplayName: formValue.newTenantDisplayName.trim() } : {}),
      endUserAssertionEnabled: formValue.endUserAssertionEnabled,
    })
    approveOpen.value = false
    await loadRequests()
    await reloadTenants()
    await reloadApplications()
    showClaimTokenOnce(`${target.appId} 的一次性领取令牌`, result.claimToken)
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

function openReject(row: ApplicationRegistrationRequest) {
  rejectTarget.value = row
  rejectReason.value = ''
  rejectOpen.value = true
}

async function submitReject() {
  const target = rejectTarget.value
  if (!target) return
  try {
    await adminApi.applicationRequests.reject(target.requestId, rejectReason.value.trim() || '管理员拒绝')
    rejectOpen.value = false
    await loadRequests()
    ElMessage.success('已拒绝该申请，应用系统可重新提交')
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

async function reissue(row: ApplicationRegistrationRequest) {
  try {
    const result = await adminApi.applicationRequests.reissueClaim(row.requestId)
    showClaimTokenOnce(`${row.appId} 的重签领取令牌`, result.claimToken)
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}
</script>

<template>
  <div class="page">
    <el-tabs v-model="activeTab">
      <el-tab-pane label="已注册应用" name="applications">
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
      </el-tab-pane>

      <el-tab-pane :label="`自助接入申请 (${pendingCount})`" name="requests">
        <div class="page-head">
          <h2>待审批申请</h2>
          <el-button @click="loadRequests">刷新</el-button>
        </div>
        <el-alert
          type="info"
          show-icon
          class="alert"
          title="应用系统自助提交申请后，管理员在此决定归属租户并批准；批准后由应用系统凭一次性令牌自行领取密钥，被拒后可重新申请。"
        />
        <el-empty v-if="!requests.length && !requestsPending" description="尚无接入申请" />
        <el-table v-else :data="requests" v-loading="requestsPending" stripe>
          <el-table-column prop="appId" label="App ID" min-width="140" />
          <el-table-column prop="displayName" label="名称" min-width="120" />
          <el-table-column prop="contact" label="联系人" min-width="150" />
          <el-table-column prop="purpose" label="用途" min-width="160" />
          <el-table-column prop="status" label="状态" width="110">
            <template #default="{ row }">
              <el-tag :type="row.status === 'PENDING' ? 'warning' : row.status === 'APPROVED' ? 'success' : 'info'">
                {{ row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="tenantId" label="归属租户" min-width="120" />
          <el-table-column prop="decisionReason" label="拒绝原因" min-width="140" />
          <el-table-column label="操作" min-width="220">
            <template #default="{ row }">
              <el-button v-if="row.status === 'PENDING'" link type="success" @click="openApprove(row)">批准</el-button>
              <el-button v-if="row.status === 'PENDING'" link type="danger" @click="openReject(row)">拒绝</el-button>
              <el-button v-if="row.status === 'APPROVED'" link type="primary" @click="reissue(row)">重签领取令牌</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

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

    <el-dialog draggable v-model="approveOpen" title="批准接入申请" width="480px">
      <el-form :model="approveForm" label-width="110px">
        <el-form-item label="候选 App ID">
          <el-input :model-value="approveTarget?.appId" disabled />
        </el-form-item>
        <el-form-item label="新建租户">
          <el-switch v-model="approveForm.newTenant" />
        </el-form-item>
        <template v-if="approveForm.newTenant">
          <el-form-item label="新租户 ID" required>
            <el-input v-model="approveForm.newTenantId" placeholder="tenant-partner" />
          </el-form-item>
          <el-form-item label="租户展示名" required>
            <el-input v-model="approveForm.newTenantDisplayName" placeholder="合作方租户" />
          </el-form-item>
        </template>
        <el-form-item v-else label="归属租户" required>
          <TenantSelect
            v-model="approveForm.tenantId"
            :tenants="tenants"
            placeholder="选择已登记租户"
            :clearable="false"
          />
        </el-form-item>
        <el-form-item label="终端用户断言">
          <el-switch v-model="approveForm.endUserAssertionEnabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="approveOpen = false">取消</el-button>
        <el-button type="primary" @click="submitApprove">批准并生成领取令牌</el-button>
      </template>
    </el-dialog>

    <el-dialog draggable v-model="rejectOpen" title="拒绝接入申请" width="420px">
      <el-form label-width="80px">
        <el-form-item label="拒绝原因">
          <el-input v-model="rejectReason" type="textarea" placeholder="选填，便于接入方补充说明后重新申请" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rejectOpen = false">取消</el-button>
        <el-button type="danger" @click="submitReject">确认拒绝</el-button>
      </template>
    </el-dialog>

    <el-dialog draggable v-model="claimTokenDialog" :title="claimTokenTarget" width="520px">
      <el-alert
        type="warning"
        show-icon
        class="alert"
        title="一次性领取令牌仅在此处显示一次，请立即通过安全渠道交给接入方；系统不保存明文，也无法再次找回。"
      />
      <el-input :model-value="claimToken" readonly />
      <template #footer>
        <el-button @click="copyClaimToken">复制令牌</el-button>
        <el-button type="primary" @click="claimTokenDialog = false; claimToken = ''">已完成交付</el-button>
      </template>
    </el-dialog>
  </div>
</template>
