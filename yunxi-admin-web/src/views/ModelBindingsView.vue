<script setup lang="ts">
import { computed, onMounted, shallowRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import type { ModelBinding, ModelCatalogView } from '../api/types'

/** 租户模型绑定管理：绑定优先于平台静态路由；摘除即回落。 */

const bindings = shallowRef<ModelBinding[]>([])
const catalog = shallowRef<ModelCatalogView[]>([])
const { sorted: tenants } = useTenants()
const pending = shallowRef(false)
const error = shallowRef<string | null>(null)

const dialogOpen = shallowRef(false)
const saving = shallowRef(false)
const form = shallowRef<ModelBinding>({ tenantId: '', modelLogicalName: '' })

const hasBindings = computed(() => bindings.value.length > 0)

async function reload() {
  pending.value = true
  error.value = null
  try {
    ;[bindings.value, catalog.value] = await Promise.all([
      adminApi.modelBindings.list(),
      adminApi.modelCatalog.list(),
    ])
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : String(cause)
  } finally {
    pending.value = false
  }
}

onMounted(reload)

function openCreate() {
  form.value = { tenantId: '', modelLogicalName: '' }
  dialogOpen.value = true
}

async function onSave() {
  if (!form.value.tenantId.trim()) {
    ElMessage.warning('请选择租户')
    return
  }
  if (!form.value.modelLogicalName) {
    ElMessage.warning('请选择绑定的模型目录条目')
    return
  }
  saving.value = true
  try {
    await adminApi.modelBindings.save({ ...form.value })
    dialogOpen.value = false
    ElMessage.success('已保存，该租户逐调用路由即采用绑定模型')
    await reload()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    saving.value = false
  }
}

async function onRemove(row: ModelBinding) {
  try {
    await ElMessageBox.confirm(
      `摘除租户 ${row.tenantId} 的模型绑定？该租户将回落平台静态路由。`,
      '确认摘除',
      { type: 'warning' },
    )
    await adminApi.modelBindings.remove(row.tenantId)
    ElMessage.success('已摘除')
    await reload()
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
      <h2>租户模型绑定</h2>
      <div class="head-actions">
        <el-button @click="reload">刷新</el-button>
        <el-button type="primary" @click="openCreate">新增绑定</el-button>
      </div>
    </div>

    <p class="hint">
      每租户一条绑定，指向模型目录逻辑名：绑定租户的逐调用路由优先采用绑定模型；
      未绑定 / 摘除后回落平台静态路由（零行为变化）。
    </p>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="!hasBindings && !pending" description="尚无租户绑定（全部回落平台静态路由）" />

    <el-table v-else :data="bindings" v-loading="pending" stripe>
      <el-table-column prop="tenantId" label="租户" min-width="160" />
      <el-table-column prop="modelLogicalName" label="绑定模型（逻辑名）" min-width="160" />
      <el-table-column label="模型详情" min-width="220">
        <template #default="{ row }">
          <span v-if="catalog.find((c) => c.logicalName === row.modelLogicalName)">
            {{ catalog.find((c) => c.logicalName === row.modelLogicalName)?.provider }}
            /
            {{ catalog.find((c) => c.logicalName === row.modelLogicalName)?.modelName }}
          </span>
          <span v-else class="missing">条目缺失（运行时回落静态路由）</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="100">
        <template #default="{ row }">
          <el-button link type="danger" @click="onRemove(row)">摘除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog draggable v-model="dialogOpen" title="新增租户模型绑定" width="520px">
      <el-form label-width="130px">
        <el-form-item label="租户" required>
          <TenantSelect v-model="form.tenantId" :tenants="tenants" placeholder="从已登记租户中选择" :clearable="false" />
        </el-form-item>
        <el-form-item label="绑定模型" required>
          <el-select v-model="form.modelLogicalName" placeholder="选择模型目录条目" style="width: 100%">
            <el-option
              v-for="entry in catalog"
              :key="entry.logicalName"
              :label="`${entry.logicalName}（${entry.provider}/${entry.modelName}）`"
              :value="entry.logicalName"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onSave">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.missing { color: var(--el-color-danger); }
</style>
