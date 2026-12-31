<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import IdentitySelect from '../components/IdentitySelect.vue'
import IsoDateTimePicker from '../components/IsoDateTimePicker.vue'
import { formatDateTime, isoToWallClock } from '../utils/format'
import type { Bill } from '../api/types'

const { sorted: tenants } = useTenants()
const tenantId = ref('')
const bills = ref<readonly Bill[]>([])
const pending = shallowRef(false)

watch(
  tenants,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

function isoDate(d: Date): string {
  return `${d.toISOString().slice(0, 19)}Z`
}

const genForm = reactive({
  orgId: '',
  from: '',
  to: isoDate(new Date()),
})

const genValid = computed(() => {
  if (!tenantId.value.trim() || !genForm.from || !genForm.to) return false
  return genForm.from < genForm.to
})

async function loadBills() {
  if (!tenantId.value.trim()) return
  pending.value = true
  try {
    bills.value = await adminApi.billing.listBills(tenantId.value.trim(), genForm.orgId.trim() || undefined)
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

watch([tenantId, () => genForm.orgId], () => void loadBills())

async function generate() {
  pending.value = true
  try {
    const bill = await adminApi.billing.generateBill(tenantId.value.trim(), {
      orgId: genForm.orgId.trim() || undefined,
      from: genForm.from,
      to: genForm.to,
    })
    ElMessage.success(
      bill.unpricedRows > 0
        ? `账单已生成（${bill.unpricedRows} 行未命中价目，已标记）`
        : '账单已生成',
    )
    detail.value = bill
    detailOpen.value = true
    await loadBills()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

const detailOpen = shallowRef(false)
const detail = shallowRef<Bill | null>(null)

async function openDetail(tenant: string, billId: number) {
  pending.value = true
  try {
    detail.value = await adminApi.billing.billDetail(tenant, billId)
    detailOpen.value = true
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>金额账单</h2>
      <el-button :disabled="!tenantId" :loading="pending" @click="loadBills">刷新</el-button>
    </div>

    <p class="hint">
      账单是不可变快照：按账期 [起, 止) 与 scope 生成，同账期 + scope 重复生成返回既有账单（幂等）。
      金额由用量按命中价目以 BigDecimal 精确计算——价目按「模型 × token 类别」解析，精确模型未命中回退租户默认兜底价；
      明细行按机构 / 站点 / 用户 / 模型分组，可逐行对账。未命中价目的用量行会被标记，不按 0 静默吞掉。
      账单仅汇总客户可计费（CUSTOMER_BILLABLE）用量；平台自耗（如 AI 诊断等平台内部调用）不进入客户账单，可在
      <RouterLink to="/usage">「用量对账」</RouterLink> 查看平台自耗成本。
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
      <h3 class="section-title">生成账单（{{ tenantId }}）</h3>
      <el-form :model="genForm" label-width="130px" class="gen-form">
        <el-form-item label="机构 scope">
          <IdentitySelect v-model="genForm.orgId" :tenant-id="tenantId" kind="org" placeholder="留空 = 整租户账单" class="limit-input" />
        </el-form-item>
        <el-form-item label="账期起（含）" required>
          <IsoDateTimePicker v-model="genForm.from" placeholder="账期起" />
        </el-form-item>
        <el-form-item label="账期止（不含）" required>
          <IsoDateTimePicker v-model="genForm.to" placeholder="账期止" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="!genValid" :loading="pending" @click="generate">生成账单</el-button>
        </el-form-item>
      </el-form>

      <h3 class="section-title">账单列表（{{ bills.length }}）</h3>
      <el-table :data="bills" v-loading="pending" stripe empty-text="该 scope 暂无账单">
        <el-table-column prop="orgId" label="机构 scope" min-width="140">
          <template #default="{ row }">{{ row.orgId || '整租户' }}</template>
        </el-table-column>
        <el-table-column prop="periodFrom" label="账期起" min-width="200">
          <template #default="{ row }">{{ isoToWallClock(row.periodFrom) }}</template>
        </el-table-column>
        <el-table-column prop="periodTo" label="账期止" min-width="200">
          <template #default="{ row }">{{ isoToWallClock(row.periodTo) }}</template>
        </el-table-column>
        <el-table-column prop="currency" label="币种" width="90" />
        <el-table-column prop="totalAmount" label="金额" min-width="140" />
        <el-table-column prop="unpricedRows" label="未计价行" width="110">
          <template #default="{ row }">
            <el-tag :type="row.unpricedRows > 0 ? 'warning' : 'success'" size="small">
              {{ row.unpricedRows }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(tenantId, row.id)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </template>
    <el-empty v-else description="请选择租户以生成与查看账单" />

    <el-dialog draggable v-model="detailOpen" title="账单明细（逐行对账）" width="860px">
      <template v-if="detail">
        <el-descriptions :column="2" border size="small" class="bill-head">
          <el-descriptions-item label="租户">{{ detail.tenantId }}</el-descriptions-item>
          <el-descriptions-item label="机构 scope">{{ detail.orgId || '整租户' }}</el-descriptions-item>
          <el-descriptions-item label="账期">{{ isoToWallClock(detail.periodFrom) }} → {{ isoToWallClock(detail.periodTo) }}</el-descriptions-item>
          <el-descriptions-item label="币种">{{ detail.currency }}</el-descriptions-item>
          <el-descriptions-item label="总金额">{{ detail.totalAmount }}</el-descriptions-item>
          <el-descriptions-item label="未计价行">{{ detail.unpricedRows }}</el-descriptions-item>
          <el-descriptions-item label="生成时刻">{{ formatDateTime(detail.createdAt) }}</el-descriptions-item>
        </el-descriptions>
        <h4 class="line-title">明细行</h4>
        <el-table :data="detail.lines" stripe empty-text="该账单无明细行">
          <el-table-column prop="orgId" label="机构" min-width="120" />
          <el-table-column prop="siteId" label="站点" min-width="120" />
          <el-table-column prop="userId" label="用户" min-width="140" />
          <el-table-column prop="modelId" label="模型" min-width="180" />
          <el-table-column prop="inputTokens" label="输入 token" min-width="130" />
          <el-table-column prop="outputTokens" label="输出 token" min-width="130" />
          <el-table-column prop="amount" label="金额" min-width="130" />
          <el-table-column prop="priceVersion" label="命中价目版本" min-width="180" />
        </el-table>
      </template>
      <template #footer>
        <el-button @click="detailOpen = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.gen-form { max-width: 640px; }
.limit-input { width: 280px; }
.bill-head { margin-bottom: 16px; }
.line-title { margin: 12px 0 8px; }
</style>
