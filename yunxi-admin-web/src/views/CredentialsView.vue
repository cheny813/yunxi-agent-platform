<script setup lang="ts">
import { computed, shallowRef } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useCredentials } from '../composables/useCredentials'
import type { ApplicationCredential } from '../api/types'

const route = useRoute()
const appId = computed(() => String(route.params.appId ?? ''))
const {
  items,
  pending,
  error,
  lastSecret,
  create,
  rotate,
  revoke,
  dismissSecret,
} = useCredentials(() => appId.value)

const createOpen = shallowRef(false)
const newKeyId = shallowRef('')

async function onCreate() {
  try {
    await create(newKeyId.value.trim())
    createOpen.value = false
    newKeyId.value = ''
    ElMessage.success('凭证已创建')
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

async function onRotate(row: ApplicationCredential) {
  try {
    await ElMessageBox.confirm(
      `轮换后新密钥立即生效，旧密钥进入 GRACE 宽限期仍可使用。确认轮换 ${row.keyId}?`,
      '轮换凭证',
      { type: 'warning' },
    )
    await rotate(row.keyId)
    ElMessage.success('凭证已轮换')
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  }
}

async function onRevoke(row: ApplicationCredential) {
  try {
    await ElMessageBox.confirm(
      `撤销后使用该凭证的请求将立即被拒绝（含其他实例）。确认撤销 ${row.keyId}?`,
      '撤销凭证',
      { type: 'error' },
    )
    await revoke(row.keyId)
    ElMessage.success('凭证已撤销')
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  }
}

async function copySecret() {
  if (!lastSecret.value) return
  await navigator.clipboard.writeText(lastSecret.value)
  ElMessage.success('已复制到剪贴板')
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>凭证管理 · {{ appId }}</h2>
      <el-button type="primary" @click="createOpen = true">创建凭证</el-button>
    </div>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-table :data="items" v-loading="pending" stripe>
      <el-table-column prop="keyId" label="Key ID" min-width="140" />
      <el-table-column prop="keyPrefix" label="前缀" min-width="120" />
      <el-table-column prop="status" label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="row.status === 'ACTIVE' ? 'success' : row.status === 'GRACE' ? 'warning' : 'info'">
            {{ row.status }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="rotatedTo" label="轮换至" min-width="120" />
      <el-table-column label="操作" min-width="200">
        <template #default="{ row }">
          <el-button link type="primary" :disabled="row.status !== 'ACTIVE'" @click="onRotate(row)">轮换</el-button>
          <el-button link type="danger" :disabled="row.status === 'REVOKED'" @click="onRevoke(row)">撤销</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog draggable v-model="createOpen" title="创建凭证" width="440px">
      <el-form label-width="90px">
        <el-form-item label="Key ID" required>
          <el-input v-model="newKeyId" placeholder="primary" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!newKeyId.trim()" @click="onCreate">确定</el-button>
      </template>
    </el-dialog>

    <el-dialog draggable
      :model-value="lastSecret !== null"
      title="请立即保存 secret"
      width="520px"
      :close-on-click-modal="false"
      :show-close="false"
    >
      <el-alert type="warning" show-icon title="明文仅此一次展示，关闭后无法再次取回" />
      <p class="secret-value">{{ lastSecret }}</p>
      <p class="hint">请复制到密钥管理系统并交给接入方。忘记时可轮换，但不能找回。</p>
      <template #footer>
        <el-button @click="copySecret">复制</el-button>
        <el-button type="primary" @click="dismissSecret">我已保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 8px; }
.page-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-head h2 { margin: 0; }
.alert { margin-bottom: 16px; }
.secret-value { font-family: monospace; font-size: 15px; word-break: break-all; padding: 12px; background: #f5f7fa; border-radius: 4px; }
.hint { color: #606266; font-size: 13px; }
</style>
