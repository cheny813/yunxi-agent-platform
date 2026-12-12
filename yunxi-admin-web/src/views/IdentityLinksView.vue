<script setup lang="ts">
import { ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { UploadFile } from 'element-plus'
import { adminApi } from '../api/client'
import { useIdentityLinks } from '../composables/useIdentityLinks'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import type { IdentityLink, IdentityLinkBindRequest } from '../api/types'

const {
  items,
  pending,
  error,
  tenantFilter,
  channelFilter,
  reload,
  bind,
  unbind,
} = useIdentityLinks()
// 租户取值来自租户注册表（唯一真相源），过滤下拉与登记弹框共用同一份选项。
const { sorted: tenants } = useTenants()
watch(
  tenants,
  (list) => {
    if (!tenantFilter.value && list.length) tenantFilter.value = list[0].tenantId
  },
  { immediate: true },
)

const bindOpen = shallowRef(false)
const form = ref<IdentityLinkBindRequest>({
  tenantId: '',
  channel: '',
  externalUserKey: '',
  canonicalUserId: '',
  status: 'ACTIVE',
})

const formValid = () => {
  const f = form.value
  return !!(f.tenantId.trim() && f.channel.trim() && f.externalUserKey.trim() && f.canonicalUserId.trim())
}

async function submit() {
  try {
    await bind({
      ...form.value,
      tenantId: form.value.tenantId.trim(),
      channel: form.value.channel.trim(),
      externalUserKey: form.value.externalUserKey.trim(),
      canonicalUserId: form.value.canonicalUserId.trim(),
    })
    bindOpen.value = false
    form.value = {
      tenantId: '', channel: '', externalUserKey: '', canonicalUserId: '', status: 'ACTIVE',
    }
    ElMessage.success('绑定已登记')
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

async function onUnbind(row: IdentityLink) {
  try {
    await ElMessageBox.confirm(
      `移除 ${row.channel} 渠道用户 ${row.externalUserKey} 的绑定后，该用户将失去跨渠道统一身份。确认移除?`,
      '移除绑定',
      { type: 'warning' },
    )
    await unbind(row)
    ElMessage.success('绑定已移除')
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  }
}

// CSV 模板：下载后按列序填好再上传；首行为表头（上传时可选）；status 列可省略（默认 ACTIVE）。
const CSV_TEMPLATE
  = 'tenantId,channel,externalUserKey,canonicalUserId,status\n'
  + 'recipe,wecom,corp_user_001,zhang.san,ACTIVE\n'
  + 'recipe,dingtalk,dt_user_002,li.si\n'

function downloadTemplate() {
  // 带 BOM：电子表格软件（如 Excel）打开时才能正确识别 UTF-8 中文；上传端会容忍 BOM。
  const blob = new Blob(['\uFEFF' + CSV_TEMPLATE], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = 'identity-links-template.csv'
  anchor.click()
  URL.revokeObjectURL(url)
}

const uploadPending = shallowRef(false)

async function onUploadChange(uploadFile: UploadFile) {
  const file = uploadFile.raw
  if (!file || uploadPending.value) return
  uploadPending.value = true
  try {
    const result = await adminApi.identityLinks.uploadCsv(file)
    await ElMessageBox.alert(
      `共 ${result.total} 条：新建 ${result.created}，换绑 ${result.rebound}，无变化 ${result.unchanged}。`,
      '导入完成',
      { confirmButtonText: '知道了' },
    )
    await reload()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    uploadPending.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>渠道身份绑定</h2>
      <div class="head-actions">
        <el-button @click="downloadTemplate">下载 CSV 模板</el-button>
        <el-upload
          :show-file-list="false"
          :auto-upload="false"
          accept=".csv"
          :disabled="uploadPending"
          @change="onUploadChange"
        >
          <el-button type="warning" :loading="uploadPending">上传导入</el-button>
        </el-upload>
        <el-button @click="reload">刷新</el-button>
        <el-button type="primary" @click="bindOpen = true">登记绑定</el-button>
      </div>
    </div>

    <p class="hint">把第三方渠道的原始用户标识归一到平台统一身份，供 IM 入口在网关层完成身份归一。绑定关系由管理面维护，不对渠道用户开放自助。批量绑定可「下载 CSV 模板」→ 按列序填好 → 「上传导入」（逐条与单条绑定同语义，换绑定告警）。</p>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <div class="filters">
      <TenantSelect v-model="tenantFilter" :tenants="tenants" class="filter-select" placeholder="按租户过滤" />
      <el-input v-model="channelFilter" placeholder="按渠道过滤" clearable />
    </div>

    <el-table :data="items" v-loading="pending" stripe>
      <el-table-column prop="tenantId" label="租户" min-width="120" />
      <el-table-column prop="channel" label="渠道" min-width="110" />
      <el-table-column prop="externalUserKey" label="渠道用户标识" min-width="160" />
      <el-table-column prop="canonicalUserId" label="统一身份" min-width="160" />
      <el-table-column prop="status" label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="version" label="版本" width="80" />
      <el-table-column label="操作" width="100">
        <template #default="{ row }">
          <el-button link type="danger" @click="onUnbind(row)">移除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog draggable v-model="bindOpen" title="登记渠道身份绑定" width="500px">
      <el-form :model="form" label-width="130px">
        <el-form-item label="租户 ID" required>
          <TenantSelect
            v-model="form.tenantId"
            :tenants="tenants"
            placeholder="从已登记租户中选择"
            :clearable="false"
          />
        </el-form-item>
        <el-form-item label="渠道" required>
          <el-input v-model="form.channel" placeholder="dingtalk / wecom / feishu" />
        </el-form-item>
        <el-form-item label="渠道用户标识" required>
          <el-input v-model="form.externalUserKey" placeholder="渠道侧 userId 原值" />
        </el-form-item>
        <el-form-item label="统一身份" required>
          <el-input v-model="form.canonicalUserId" placeholder="平台 userId" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option label="ACTIVE" value="ACTIVE" />
            <el-option label="DISABLED" value="DISABLED" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="bindOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!formValid()" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

