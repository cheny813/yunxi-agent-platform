<script setup lang="ts">
import { ref, shallowRef, watch } from 'vue'
import { useTenants } from '../composables/useTenants'
import TenantSelect from './TenantSelect.vue'
import type { RuntimeAgentDeriveRequest } from '../api/types'

/** 派生对话框：只提交可覆盖字段；能力段全部继承模板、不接受 override。 */
const props = defineProps<{ modelValue: boolean }>()

const { sorted: tenants } = useTenants()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  submit: [dto: RuntimeAgentDeriveRequest]
}>()

const empty = (): RuntimeAgentDeriveRequest => ({
  templateAgentId: '',
  tenantId: '',
  localName: '',
  displayName: '',
  description: '',
  skills: [],
  createdBy: '',
})

const form = ref<RuntimeAgentDeriveRequest>(empty())
/** 技能白名单按逗号分隔输入，提交时拆成数组；为空表示继承模板全部技能。 */
const skillsText = shallowRef('')

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      form.value = empty()
      skillsText.value = ''
    }
  },
)

const valid = () => {
  const f = form.value
  // 后端同样强制 templateAgentId / tenantId / localName / createdBy 四项非空，前端校验须同口径。
  if (!(f.templateAgentId.trim() && f.tenantId.trim() && f.localName.trim() && f.createdBy.trim())) {
    return false
  }
  // 字符集与后端同口径：tenantId 不得含点（点为命名空间分隔符），localName 额外允许点，
  // 两者均不得越出框架 agentId 字符集（字母/数字/下划线/连字符）。
  const tenantOk = /^[A-Za-z0-9_-]+$/.test(f.tenantId.trim())
  const localOk = /^[A-Za-z0-9._-]+$/.test(f.localName.trim())
  return tenantOk && localOk
}

function close() {
  emit('update:modelValue', false)
}

function submit() {
  const skills = skillsText.value
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
  emit('submit', {
    ...form.value,
    templateAgentId: form.value.templateAgentId.trim(),
    tenantId: form.value.tenantId.trim(),
    localName: form.value.localName.trim(),
    displayName: form.value.displayName?.trim() || undefined,
    description: form.value.description?.trim() || undefined,
    createdBy: form.value.createdBy.trim(),
    skills: skills.length ? skills : undefined,
  })
}
</script>

<template>
  <el-dialog draggable
    :model-value="modelValue"
    title="从模板派生在线 Agent"
    width="560px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-form :model="form" label-width="120px">
      <el-form-item label="模板 Agent ID" required>
        <el-input v-model="form.templateAgentId" placeholder="发布包中已有的 agentId" />
      </el-form-item>
      <el-form-item label="租户" required>
        <TenantSelect v-model="form.tenantId" :tenants="tenants" placeholder="从已登记租户中选择" :clearable="false" />
      </el-form-item>
      <el-form-item label="本地名" required>
        <el-input v-model="form.localName" placeholder="helper" />
        <div class="field-hint">最终 agentId = runtime.{{ form.tenantId || '租户' }}.{{ form.localName || '名称' }}</div>
      </el-form-item>
      <el-form-item label="展示名">
        <el-input v-model="form.displayName" placeholder="选填，默认沿用模板" />
      </el-form-item>
      <el-form-item label="职责描述">
        <el-input v-model="form.description" type="textarea" :rows="3" placeholder="选填，同时作为系统提示词来源" />
      </el-form-item>
      <el-form-item label="技能裁剪">
        <el-input v-model="skillsText" placeholder="选填，逗号分隔；留空继承模板全部技能" />
        <div class="field-hint">仅可在模板白名单内裁剪，不能新增技能。</div>
      </el-form-item>
      <el-form-item label="创建者" required>
        <el-input v-model="form.createdBy" placeholder="登记操作者，供审计追溯（必填）" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :disabled="!valid()" @click="submit">派生草稿</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.field-hint { color: #909399; font-size: 12px; line-height: 1.4; margin-top: 4px; }
</style>
