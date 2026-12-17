<script setup lang="ts">
import { computed } from 'vue'
import { isoToWallClock, wallClockToIso } from '../utils/format'

/**
 * 账期日期公共控件：界面显示中国人习惯的 `YYYY-MM-DD HH:mm:ss`，
 * 向外仍收发定宽 ISO `YYYY-MM-DDTHH:mm:ssZ`，保证后端字典序命中语义不变。
 */
const props = defineProps<{
  modelValue: string
  placeholder?: string
  disabled?: boolean
  clearable?: boolean
}>()

const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>()

const displayValue = computed(() => isoToWallClock(props.modelValue))

function onUpdate(value: string | Date | null) {
  emit('update:modelValue', wallClockToIso(value))
}
</script>

<template>
  <el-date-picker
    :model-value="displayValue"
    type="datetime"
    value-format="YYYY-MM-DD HH:mm:ss"
    format="YYYY-MM-DD HH:mm:ss"
    :placeholder="placeholder ?? '选择日期时间'"
    :disabled="disabled ?? false"
    :clearable="clearable ?? false"
    @update:model-value="onUpdate"
  />
</template>
