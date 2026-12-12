<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { currentUsername, signIn } from '../composables/useAdminSession'

const form = reactive({
  currentPassword: '',
  newPassword: '',
  confirmPassword: '',
})
const pending = ref(false)

/** 修改口令：前端仅做一致性预检，强度与当前口令校验以后端为准（单一真相源）。 */
async function submit() {
  if (!form.currentPassword || !form.newPassword) {
    ElMessage.warning('请填写当前口令与新口令')
    return
  }
  if (form.newPassword !== form.confirmPassword) {
    ElMessage.warning('两次输入的新口令不一致')
    return
  }
  pending.value = true
  try {
    await adminApi.account.changePassword(form.currentPassword, form.newPassword)
    // Basic 凭据无服务端会话，改密成功后同步更新内存会话，后续请求以新口令携带认证头。
    signIn(currentUsername.value, form.newPassword)
    ElMessage.success('口令已修改，新口令即时生效')
    form.currentPassword = ''
    form.newPassword = ''
    form.confirmPassword = ''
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
      <h2>账号安全</h2>
    </div>

    <p class="hint">平台管理员口令存储在配置中心数据库（BCrypt 哈希），修改后跨实例即时生效，旧口令立即失效。</p>

    <el-form label-width="120px" class="form" @submit.prevent="submit">
      <el-form-item label="当前口令">
        <el-input v-model="form.currentPassword" type="password" show-password autocomplete="current-password" />
      </el-form-item>
      <el-form-item label="新口令">
        <el-input v-model="form.newPassword" type="password" show-password autocomplete="new-password" placeholder="至少 8 位" />
      </el-form-item>
      <el-form-item label="确认新口令">
        <el-input v-model="form.confirmPassword" type="password" show-password autocomplete="new-password" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="pending" @click="submit">修改口令</el-button>
      </el-form-item>
    </el-form>
  </div>
</template>

<style scoped>
.form { max-width: 480px; }
</style>
