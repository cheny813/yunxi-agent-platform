<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import IsoDateTimePicker from '../components/IsoDateTimePicker.vue'
import { formatDateTime, isoToWallClock } from '../utils/format'
import type { ModelCatalogView, TokenClass, TokenPrice } from '../api/types'

const { sorted: tenants } = useTenants()
const tenantId = ref('')
const tokenClassFilter = ref<'ALL' | TokenClass>('ALL')
const modelFilter = ref('')
const catalog = ref<readonly ModelCatalogView[]>([])
const prices = ref<readonly TokenPrice[]>([])
const pending = shallowRef(false)

onMounted(async () => {
  try {
    catalog.value = await adminApi.modelCatalog.list()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
})

watch(
  tenants,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

const filteredPrices = computed(() =>
  prices.value.filter(
    (row) =>
      (tokenClassFilter.value === 'ALL' || row.tokenClass === tokenClassFilter.value) &&
      (modelFilter.value === '' || row.modelId === modelFilter.value),
  ),
)

async function load() {
  if (!tenantId.value.trim()) return
  pending.value = true
  try {
    const cls = tokenClassFilter.value === 'ALL' ? undefined : tokenClassFilter.value
    prices.value = await adminApi.billing.listPrices(tenantId.value.trim(), cls)
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

watch([tenantId, tokenClassFilter], () => void load())

/** 价目与账本的 model_id 同一命名空间：路由决策产出的框架 id（provider:model）；多个逻辑名映射同一框架 id 时去重。 */
const modelOptions = computed(() => {
  const seen = new Map<string, string>()
  for (const entry of catalog.value) {
    const frameworkId = `${entry.provider}:${entry.modelName}`
    if (!seen.has(frameworkId)) seen.set(frameworkId, entry.logicalName)
  }
  return [...seen].map(([frameworkId, logicalName]) => ({
    value: frameworkId,
    label: `${logicalName}（${frameworkId}）`,
  }))
})

const dialogOpen = shallowRef(false)
const form = reactive({
  modelId: '',
  tokenClass: 'INPUT' as TokenClass,
  pricePerMillion: null as number | null,
  validFrom: '',
})
const formValid = computed(
  () =>
    form.pricePerMillion !== null && form.pricePerMillion >= 0 && form.validFrom.trim().length > 0,
)

function openDialog() {
  form.modelId = ''
  form.tokenClass = 'INPUT'
  form.pricePerMillion = null
  form.validFrom = ''
  dialogOpen.value = true
}

async function submit() {
  pending.value = true
  try {
    await adminApi.billing.putPrice(tenantId.value.trim(), form.tokenClass, {
      modelId: form.modelId,
      pricePerMillion: form.pricePerMillion!,
      validFrom: form.validFrom.trim(),
    })
    dialogOpen.value = false
    ElMessage.success('价目版本已写入（同键旧版本已关闭，历史保留）')
    await load()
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
      <h2>价目管理</h2>
      <el-button :disabled="!tenantId" :loading="pending" @click="load">刷新</el-button>
    </div>

    <p class="hint">
      价目是金额计算的唯一真相源，存于 DB 版本表（append-only），按「模型 × token 类别」计价：modelId
      为框架模型 id（provider:model，与用量账本 model_id / 路由决策同一命名空间）；留空表示租户默认兜底价（未精确配置的模型回退到它）。
      改价 = 关闭同键旧版本 + 插入新版本（同一事务），历史永久保留供对账；按用量时刻以 [生效起点, 生效终点) 命中单价。
    </p>

    <div class="filters">
      <TenantSelect
        v-model="tenantId"
        :tenants="tenants"
        class="tenant-select"
        placeholder="租户（必填）"
        :clearable="false"
      />
      <el-select v-model="tokenClassFilter" class="class-filter">
        <el-option label="全部类别" value="ALL" />
        <el-option label="INPUT（输入）" value="INPUT" />
        <el-option label="OUTPUT（输出）" value="OUTPUT" />
      </el-select>
      <el-select v-model="modelFilter" class="model-filter" clearable filterable placeholder="全部模型">
        <el-option
          v-for="opt in modelOptions"
          :key="opt.value"
          :label="opt.label"
          :value="opt.value"
        />
      </el-select>
    </div>

    <template v-if="tenantId">
      <div class="section-head">
        <h3 class="section-title">价目版本（{{ tenantId }}）</h3>
        <el-button type="primary" @click="openDialog">新增价目版本</el-button>
      </div>
      <el-table :data="filteredPrices" v-loading="pending" stripe empty-text="该租户暂无价目版本">
        <el-table-column label="模型" min-width="200">
          <template #default="{ row }">
            <span v-if="row.modelId">{{ row.modelId }}</span>
            <el-tag v-else type="warning" size="small">默认兜底价</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="tokenClass" label="类别" width="110" />
        <el-table-column prop="pricePerMillion" label="单价 / 百万 token" min-width="160" />
        <el-table-column prop="validFrom" label="生效起点" min-width="200">
          <template #default="{ row }">{{ isoToWallClock(row.validFrom) }}</template>
        </el-table-column>
        <el-table-column prop="validTo" label="生效终点" min-width="200">
          <template #default="{ row }">{{ row.validTo ? isoToWallClock(row.validTo) : '至今（当前版本）' }}</template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时刻" min-width="200">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="row.validTo ? 'info' : 'success'" size="small">
              {{ row.validTo ? '历史' : '生效中' }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
    </template>
    <el-empty v-else description="请选择租户以维护价目" />

    <el-dialog draggable v-model="dialogOpen" title="新增价目版本" width="520px">
      <el-form label-width="170px">
        <el-form-item label="模型（可留空）">
          <el-select
            v-model="form.modelId"
            class="limit-input"
            clearable
            filterable
            placeholder="选择框架模型 id（provider:model）"
          >
            <el-option label="（留空 = 租户默认兜底价）" value="" />
            <el-option
              v-for="opt in modelOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="token 类别" required>
          <el-select v-model="form.tokenClass" class="limit-input">
            <el-option label="INPUT（输入）" value="INPUT" />
            <el-option label="OUTPUT（输出）" value="OUTPUT" />
          </el-select>
        </el-form-item>
        <el-form-item label="单价 / 百万 token" required>
          <el-input-number v-model="form.pricePerMillion" :min="0" :precision="6" :controls="false" class="limit-input" />
        </el-form-item>
        <el-form-item label="生效起点" required>
          <IsoDateTimePicker v-model="form.validFrom" placeholder="生效起点" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!formValid" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.model-filter { width: 220px; }
</style>
