<script setup lang="ts">
import type { RuntimeAgentVersion } from '../api/types'

/** 版本历史对话框：只读列表 + 回滚动作（历史行只追加，回滚回写 head 不删历史）。 */
defineProps<{
  modelValue: boolean
  agentId: string
  versions: readonly RuntimeAgentVersion[]
  pending: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  rollback: [version: number]
  viewYaml: [version: number]
}>()
</script>

<template>
  <el-dialog draggable
    :model-value="modelValue"
    :title="`版本历史 · ${agentId}`"
    width="720px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-table :data="versions" v-loading="pending" stripe empty-text="尚无历史版本">
      <el-table-column prop="version" label="版本" width="90" />
      <el-table-column prop="status" label="状态" width="120" />
      <el-table-column prop="createdBy" label="操作者" min-width="120" />
      <el-table-column prop="createdAt" label="固化时间" min-width="180" />
      <el-table-column prop="note" label="备注" min-width="160" />
      <el-table-column label="操作" width="180">
        <template #default="{ row }">
          <el-button link type="info" @click="emit('viewYaml', row.version)">查看 YAML</el-button>
          <el-button link type="primary" @click="emit('rollback', row.version)">回滚</el-button>
        </template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">关闭</el-button>
    </template>
  </el-dialog>
</template>
