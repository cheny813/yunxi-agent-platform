<script setup lang="ts">
import { computed } from 'vue'
import { tenantLabel } from '../composables/useTenants'
import type { TenantRecord } from '../api/types'

/**
 * 租户下拉（全管理端统一的租户选择控件）：选项显示「租户ID（租户名）」，
 * 列表由页面经 useTenants 提供（租户注册表为唯一真相源）。
 */

const props = defineProps<{
  modelValue: string
  tenants: readonly TenantRecord[]
  placeholder?: string
  clearable?: boolean
  disabled?: boolean
}>()

const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>()

const options = computed(() =>
  props.tenants.map((tenant) => ({ value: tenant.tenantId, label: tenantLabel(tenant) })),
)
</script>

<template>
  <el-select
    :model-value="modelValue"
    filterable
    :clearable="clearable ?? true"
    :disabled="disabled ?? false"
    :placeholder="placeholder ?? '选择租户'"
    @update:model-value="emit('update:modelValue', $event as string)"
  >
    <el-option
      v-for="option in options"
      :key="option.value"
      :label="option.label"
      :value="option.value"
    />
  </el-select>
</template>
