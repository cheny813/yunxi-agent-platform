<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import type { OrgDirectory } from '../api/types'

/**
 * 机构目录：管理端维护的权威机构元数据。机构在租户内成树（parentOrgId 表达层级），
 * nature（养老机构/助餐点等）为纯展示分组，框架与运行时不读取；displayName 覆盖第三方自报名。
 */
const { sorted: tenants } = useTenants()
const tenantId = ref('')
watch(
  tenants,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

const orgs = ref<readonly OrgDirectory[]>([])
const pending = shallowRef(false)

async function load() {
  if (!tenantId.value.trim()) return
  pending.value = true
  try {
    orgs.value = await adminApi.identityCatalog.listOrgs(tenantId.value.trim())
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}
watch(tenantId, () => void load())

const orgById = computed(() => new Map(orgs.value.map((o) => [o.orgId, o])))
function parentLabel(parentId: string): string {
  if (!parentId) return '（顶层）'
  return orgById.value.get(parentId)?.displayName || parentId
}

const dialogOpen = shallowRef(false)
const editing = shallowRef(false)
const form = reactive({
  orgId: '',
  parentOrgId: '',
  nature: '',
  displayName: '',
})
const formValid = computed(() => !!form.orgId.trim() && form.orgId.trim() !== form.parentOrgId.trim())

const parentOptions = computed(() =>
  orgs.value
    .filter((o) => o.orgId !== form.orgId)
    .map((o) => ({ value: o.orgId, label: `${o.displayName || o.orgId}（${o.orgId}）` })),
)

function openCreate() {
  editing.value = false
  Object.assign(form, { orgId: '', parentOrgId: '', nature: '', displayName: '' })
  dialogOpen.value = true
}

function openEdit(row: OrgDirectory) {
  editing.value = true
  Object.assign(form, {
    orgId: row.orgId,
    parentOrgId: row.parentOrgId,
    nature: row.nature,
    displayName: row.displayName,
  })
  dialogOpen.value = true
}

async function submit() {
  pending.value = true
  try {
    await adminApi.identityCatalog.putOrg(tenantId.value.trim(), {
      orgId: form.orgId.trim(),
      parentOrgId: form.parentOrgId.trim(),
      nature: form.nature.trim(),
      displayName: form.displayName.trim(),
    })
    dialogOpen.value = false
    ElMessage.success(editing.value ? '机构已更新' : '机构已新增')
    await load()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

async function remove(row: OrgDirectory) {
  try {
    await ElMessageBox.confirm(
      `移除机构 ${row.displayName || row.orgId} 的目录条目？观测到的身份候选不受影响，但将失去权威显示名与层级。确认移除?`,
      '移除机构目录',
      { type: 'warning' },
    )
  } catch {
    return
  }
  pending.value = true
  try {
    await adminApi.identityCatalog.deleteOrg(tenantId.value.trim(), row.orgId)
    ElMessage.success('机构已移除')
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
      <h2>机构目录</h2>
      <el-button :disabled="!tenantId" :loading="pending" @click="load">刷新</el-button>
    </div>

    <p class="hint">
      机构是租户内的层级 scope，最终下挂用户；toC 产品可直接把用户挂在租户下、无需机构。机构性质（养老机构 / 助餐点等）只是展示分组元数据，框架与运行时不读取；权威显示名会覆盖第三方自报的展示名。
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
      <div class="section-head">
        <h3 class="section-title">机构列表（{{ orgs.length }}）</h3>
        <el-button type="primary" @click="openCreate">新增机构</el-button>
      </div>
      <el-table :data="orgs" v-loading="pending" stripe row-key="orgId" empty-text="该租户暂无机构目录条目">
        <el-table-column prop="orgId" label="机构 ID" min-width="180" />
        <el-table-column prop="displayName" label="显示名" min-width="180">
          <template #default="{ row }">{{ row.displayName || '—' }}</template>
        </el-table-column>
        <el-table-column prop="nature" label="机构性质" min-width="140">
          <template #default="{ row }">{{ row.nature || '—' }}</template>
        </el-table-column>
        <el-table-column label="父机构" min-width="180">
          <template #default="{ row }">{{ parentLabel(row.parentOrgId) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="150">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="danger" @click="remove(row)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </template>
    <el-empty v-else description="请选择租户以维护机构目录" />

    <el-dialog draggable v-model="dialogOpen" :title="editing ? '编辑机构' : '新增机构'" width="520px">
      <el-form label-width="120px">
        <el-form-item label="机构 ID" required>
          <el-input v-model="form.orgId" :disabled="editing" placeholder="对应 JWT org_id / 自报 org" />
        </el-form-item>
        <el-form-item label="父机构">
          <el-select v-model="form.parentOrgId" filterable clearable placeholder="留空 = 顶层机构">
            <el-option label="（顶层）" value="" />
            <el-option v-for="o in parentOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="机构性质">
          <el-input v-model="form.nature" placeholder="养老机构 / 助餐点等（仅展示）" />
        </el-form-item>
        <el-form-item label="显示名">
          <el-input v-model="form.displayName" placeholder="权威显示名，覆盖自报名" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!formValid" :loading="pending" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.section-head { display: flex; justify-content: space-between; align-items: center; margin-top: 8px; }
.section-head .section-title { margin: 0; }
</style>
