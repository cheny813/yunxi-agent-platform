<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/client'
import type { AdminGrantRequest, AdminTenantScope, AdminUserView } from '../api/types'
import { currentMe } from '../composables/useAdminPermission'
import { useTenants } from '../composables/useTenants'
import { buildMenuPermissionTree } from '../menu'

const users = ref<AdminUserView[]>([])
const menuCodes = ref<string[]>([])
const loading = ref(false)
const createVisible = ref(false)
const grantVisible = ref(false)
const pending = ref(false)
const selectedUser = ref<AdminUserView | null>(null)
const { sorted: tenants } = useTenants()

const form = reactive({ username: '', password: '', confirmPassword: '' })
const grantForm = reactive<AdminGrantRequest>({
  menuPermissions: [],
  tenantScope: 'ALL',
  allowedTenantIds: [],
})

const canManageUsers = computed(() => currentMe.value?.menuPermissions.includes('*') ?? false)
const menuTree = computed(() => buildMenuPermissionTree(menuCodes.value))
/** 全权限是后端哨兵值，不属于任何菜单，单独勾选，与菜单树互斥。 */
const allMenus = computed<boolean>({
  get: () => grantForm.menuPermissions.includes('*'),
  set: (checked) => {
    grantForm.menuPermissions = checked ? ['*'] : []
  },
})
/** 勾选一级分组时 TreeSelect 回传其下全部叶子权限码；分组键只是 UI 节点，不提交后端。 */
const menuSelection = computed<string[]>({
  get: () => [...grantForm.menuPermissions],
  set: (values) => {
    grantForm.menuPermissions = values.filter((value) => !value.startsWith('group:'))
  },
})

async function load() {
  loading.value = true
  try {
    const [userPage, catalog] = await Promise.all([
      adminApi.users.list(),
      adminApi.users.menuCatalog(),
    ])
    users.value = userPage.users
    menuCodes.value = catalog.codes
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    loading.value = false
  }
}

async function submitCreate() {
  if (!form.username || !form.password) {
    ElMessage.warning('请填写用户名与口令')
    return
  }
  if (form.password !== form.confirmPassword) {
    ElMessage.warning('两次输入的口令不一致')
    return
  }
  pending.value = true
  try {
    await adminApi.users.create(form.username, form.password)
    ElMessage.success(`用户 ${form.username} 已创建，可立即登录`)
    createVisible.value = false
    form.username = ''
    form.password = ''
    form.confirmPassword = ''
    await load()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

async function changeStatus(user: AdminUserView) {
  const target = user.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  pending.value = true
  try {
    await adminApi.users.changeStatus(user.username, target)
    ElMessage.success(`用户 ${user.username} 已${target === 'DISABLED' ? '停用' : '启用'}`)
    await load()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

async function removeUser(user: AdminUserView) {
  try {
    await ElMessageBox.confirm(`确认删除用户 ${user.username}？该操作不可撤销。`, '删除用户', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  pending.value = true
  try {
    await adminApi.users.remove(user.username)
    ElMessage.success(`用户 ${user.username} 已删除`)
    await load()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

function openGrant(user: AdminUserView) {
  selectedUser.value = user
  grantForm.menuPermissions = [...user.menuPermissions]
  grantForm.tenantScope = user.tenantScope
  grantForm.allowedTenantIds = [...user.allowedTenantIds]
  grantVisible.value = true
}

async function submitGrant() {
  if (!selectedUser.value) return
  if (grantForm.menuPermissions.length === 0) {
    ElMessage.warning('至少选择一个菜单权限')
    return
  }
  if (grantForm.tenantScope === 'LIST' && grantForm.allowedTenantIds.length === 0) {
    ElMessage.warning('白名单租户范围必须至少选择一个租户')
    return
  }
  pending.value = true
  try {
    await adminApi.users.grant(selectedUser.value.username, grantForm)
    ElMessage.success(`用户 ${selectedUser.value.username} 授权已更新`)
    grantVisible.value = false
    await load()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>用户管理</h2>
      <el-button type="primary" :disabled="!canManageUsers" @click="createVisible = true">添加用户</el-button>
    </div>

    <p class="hint">
      平台管理员账号存储在配置中心数据库（BCrypt 哈希，明文不落库）。新账号初始为全权限，可按需回收；
      菜单权限决定可见页面，租户白名单决定可访问的数据。只有全权限管理员可变更账号或授权。
    </p>

    <el-table v-loading="loading" :data="users">
      <el-table-column prop="username" label="用户名" />
      <el-table-column prop="status" label="状态">
        <template #default="{ row }">
          <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="updatedAt" label="凭证更新时间" />
      <el-table-column label="操作" width="260">
        <template #default="{ row }">
          <el-button link type="primary" :disabled="!canManageUsers" @click="openGrant(row)">授权</el-button>
          <el-button link :disabled="!canManageUsers" @click="changeStatus(row)">
            {{ row.status === 'ACTIVE' ? '停用' : '启用' }}
          </el-button>
          <el-button link type="danger" :disabled="!canManageUsers" @click="removeUser(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="createVisible" title="添加用户" width="440px">
      <el-form label-width="130px" @submit.prevent="submitCreate">
        <el-form-item label="用户名">
          <el-input v-model="form.username" autocomplete="off" placeholder="字母、数字、下划线、点或连字符" />
        </el-form-item>
        <el-form-item label="口令">
          <el-input v-model="form.password" type="password" show-password autocomplete="new-password"
            placeholder="至少 8 位" />
        </el-form-item>
        <el-form-item label="确认口令">
          <el-input v-model="form.confirmPassword" type="password" show-password autocomplete="new-password" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="pending" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="grantVisible" :title="`授权 · ${selectedUser?.username ?? ''}`" width="620px">
      <el-form label-width="130px">
        <el-form-item label="菜单权限">
          <el-checkbox v-model="allMenus" label="全部菜单（*）" />
          <el-tree-select
            v-if="!allMenus"
            v-model="menuSelection"
            class="menu-tree-select"
            :data="menuTree"
            node-key="value"
            :props="{ label: 'label', children: 'children' }"
            multiple
            show-checkbox
            check-on-click-node
            filterable
            default-expand-all
            collapse-tags
            collapse-tags-tooltip
            placeholder="选择菜单权限，勾选一级菜单可全选其下二级菜单"
          >
            <template #default="{ data }">
              <span>{{ data.label }}</span>
              <span v-if="data.value.startsWith('/')" class="menu-code">（{{ data.value }}）</span>
            </template>
          </el-tree-select>
          <div class="menu-hint">
            全部菜单与逐项授权互斥。菜单树与侧边栏一一对应：勾选一级菜单分组会自动全选其下全部二级菜单，支持搜索过滤（共 {{ menuCodes.length }} 个权限码）。
          </div>
        </el-form-item>
        <el-form-item label="租户数据域">
          <el-radio-group v-model="grantForm.tenantScope">
            <el-radio value="ALL">全部租户</el-radio>
            <el-radio value="LIST">白名单租户</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="grantForm.tenantScope === 'LIST'" label="白名单租户">
          <el-select v-model="grantForm.allowedTenantIds" multiple filterable placeholder="选择租户">
            <el-option v-for="tenant in tenants" :key="tenant.tenantId" :label="tenant.tenantId"
              :value="tenant.tenantId" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="grantVisible = false">取消</el-button>
        <el-button type="primary" :loading="pending" @click="submitGrant">保存授权</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.menu-tree-select {
  width: 100%;
}

.menu-code {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.menu-hint {
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}
</style>
