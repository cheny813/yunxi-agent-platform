<script setup lang="ts">
import { ref, shallowRef, watch } from 'vue'
import { adminApi } from '../api/client'
import type { IdentityCandidate } from '../api/types'

/**
 * 身份候选下拉（机构 / 用户通用）：选项来自观测表候选（目录权威名 > 自报名 > 原始 ID），
 * filterable + allow-create——可搜索现网调用过的身份，也可直接输入自定义 ID（运行时 claim
 * 未出现过的值）。提交值始终是原始 ID 字符串，不改写 claim 语义。
 */
const props = defineProps<{
  modelValue: string
  tenantId: string
  kind: 'org' | 'user'
  /** 用户候选可按应用与机构进一步过滤；机构候选仅按 app 过滤。 */
  appId?: string
  orgId?: string
  placeholder?: string
  clearable?: boolean
  disabled?: boolean
}>()

const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>()

const candidates = shallowRef<readonly IdentityCandidate[]>([])
const loading = shallowRef(false)
const remoteQuery = ref('')

async function load() {
  if (!props.tenantId.trim()) {
    candidates.value = []
    return
  }
  loading.value = true
  try {
    const result = await adminApi.identityCatalog.candidates(props.tenantId.trim(), {
      appId: props.appId || undefined,
      orgId: props.kind === 'user' ? props.orgId || undefined : undefined,
      q: remoteQuery.value.trim() || undefined,
    })
    candidates.value = props.kind === 'org' ? result.orgs : result.users
  } catch {
    // 候选加载失败不阻断录入：仍可 allow-create 手工输入。
    candidates.value = []
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.tenantId, props.appId, props.kind, props.kind === 'user' ? props.orgId : ''],
  () => {
    remoteQuery.value = ''
    void load()
  },
  { immediate: true },
)

function onSearch(query: string) {
  remoteQuery.value = query
  void load()
}
</script>

<template>
  <el-select
    :model-value="modelValue"
    filterable
    allow-create
    default-first-option
    remote
    :remote-method="onSearch"
    :loading="loading"
    :clearable="clearable ?? true"
    :disabled="disabled ?? false"
    :placeholder="placeholder ?? (kind === 'org' ? '选择或输入机构 ID' : '选择或输入用户 ID')"
    @update:model-value="emit('update:modelValue', $event as string)"
  >
    <el-option
      v-for="option in candidates"
      :key="option.id"
      :label="option.displayName"
      :value="option.id"
    >
      <span>{{ option.displayName }}</span>
      <span v-if="option.displayName !== option.id" class="candidate-id">{{ option.id }}</span>
      <span v-if="option.source === 'REPORTED'" class="candidate-tag">自报</span>
    </el-option>
  </el-select>
</template>

<style scoped>
.candidate-id { color: var(--yunxi-muted); font-size: 12px; margin-left: 8px; }
.candidate-tag { color: var(--yunxi-muted); font-size: 11px; margin-left: 8px; }
</style>
