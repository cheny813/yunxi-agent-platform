<script setup lang="ts">
import { computed, shallowRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRuntimeAgents } from '../composables/useRuntimeAgents'
import RuntimeAgentDeriveDialog from '../components/RuntimeAgentDeriveDialog.vue'
import RuntimeAgentVersionsDialog from '../components/RuntimeAgentVersionsDialog.vue'
import type { RuntimeAgentDefinition, RuntimeAgentDeriveRequest } from '../api/types'

const {
  sorted,
  pending,
  error,
  versions,
  versionsFor,
  versionsPending,
  definitionYaml,
  reload,
  loadVersions,
  derive,
  publish,
  rollback,
  remove,
} = useRuntimeAgents()

const deriveOpen = shallowRef(false)
const historyOpen = shallowRef(false)
const selected = shallowRef<RuntimeAgentDefinition | null>(null)
const yamlOpen = shallowRef(false)
const yamlText = shallowRef('')
const yamlTitle = shallowRef('')
const yamlPending = shallowRef(false)
const yamlError = shallowRef<string | null>(null)

const statusTagType = (status: RuntimeAgentDefinition['status']): 'info' | 'success' | 'warning' =>
  status === 'PUBLISHED' ? 'success' : status === 'ARCHIVED' ? 'warning' : 'info'

const operator = 'admin-console'
const hasAgents = computed(() => sorted.value.length > 0)

async function onDerive(dto: RuntimeAgentDeriveRequest) {
  try {
    await derive(dto)
    deriveOpen.value = false
    ElMessage.success('草稿已派生，发布后方可装配')
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

async function onPublish(row: RuntimeAgentDefinition) {
  try {
    await publish(row.agentId, { operator })
    ElMessage.success('已发布，本实例即时生效')
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
}

async function onHistory(row: RuntimeAgentDefinition) {
  selected.value = row
  historyOpen.value = true
  await loadVersions(row.agentId)
}

async function onYaml(row: RuntimeAgentDefinition, version?: number) {
  selected.value = row
  yamlTitle.value = version === undefined ? `${row.agentId} · 当前定义` : `${row.agentId} · v${version}`
  yamlText.value = ''
  yamlError.value = null
  yamlPending.value = true
  yamlOpen.value = true
  try {
    yamlText.value = await definitionYaml(row.agentId, version)
  } catch (cause) {
    yamlError.value = cause instanceof Error ? cause.message : String(cause)
  } finally {
    yamlPending.value = false
  }
}

function onVersionYaml(version: number) {
  const row = selected.value
  if (row) void onYaml(row, version)
}

async function onRollback(version: number) {
  const row = selected.value
  if (!row) return
  try {
    await ElMessageBox.confirm(
      `回滚 ${row.agentId} 到 v${version}？当前 head 将被历史版本覆盖，历史行保留。`,
      '确认回滚',
      { type: 'warning' },
    )
    await rollback(row.agentId, version, { operator, note: `回滚至 v${version}` })
    await loadVersions(row.agentId)
    ElMessage.success('已回滚')
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  }
}

async function onRemove(row: RuntimeAgentDefinition) {
  try {
    await ElMessageBox.confirm(
      `摘除在线定义 ${row.agentId}？版本历史一并删除，已装配 Agent 随下次全量装配移除。`,
      '确认摘除',
      { type: 'error' },
    )
    await remove(row.agentId, { operator })
    ElMessage.success('已摘除')
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>在线 Agent 管理</h2>
      <div class="head-actions">
        <el-button @click="reload">刷新</el-button>
        <el-button type="primary" @click="deriveOpen = true">从模板派生</el-button>
      </div>
    </div>

    <p class="hint">在线定义与发布包物理隔离，agentId 强制 runtime:&lt;租户&gt;:&lt;名称&gt; 命名空间。能力段全部继承模板，仅展示字段与白名单内技能可覆盖；发布通过门禁后读侧可见。</p>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="!hasAgents && !pending" description="尚无在线 Agent 定义" />

    <el-table v-else :data="sorted" v-loading="pending" stripe>
      <el-table-column prop="agentId" label="Agent ID" min-width="220" />
      <el-table-column label="展示名" min-width="140">
        <template #default="{ row }">{{ row.spec?.identity?.name ?? '—' }}</template>
      </el-table-column>
      <el-table-column prop="tenantId" label="租户" min-width="120" />
      <el-table-column prop="version" label="版本" width="80" />
      <el-table-column prop="status" label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="statusTagType(row.status as RuntimeAgentDefinition['status'])">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createdBy" label="创建者" min-width="120" />
      <el-table-column label="操作" min-width="360">
        <template #default="{ row }">
          <el-button link type="info" @click="onYaml(row)">查看 YAML</el-button>
          <el-button
            link type="success"
            :disabled="row.status === 'PUBLISHED'"
            @click="onPublish(row)"
          >发布</el-button>
          <el-button link type="primary" @click="onHistory(row)">版本历史</el-button>
          <el-button link type="danger" @click="onRemove(row)">摘除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <RuntimeAgentDeriveDialog
      v-model="deriveOpen"
      @submit="onDerive"
    />

    <RuntimeAgentVersionsDialog
      v-model="historyOpen"
      :agent-id="selected?.agentId ?? ''"
      :versions="versions"
      :pending="versionsPending"
      @rollback="onRollback"
      @view-yaml="onVersionYaml"
    />

    <el-dialog draggable v-model="yamlOpen" :title="yamlTitle" width="760px">
      <el-alert v-if="yamlError" :title="yamlError" type="error" show-icon class="alert" />
      <pre v-loading="yamlPending" class="yaml-view">{{ yamlText }}</pre>
      <template #footer>
        <el-button @click="yamlOpen = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 8px; }
.page-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.page-head h2 { margin: 0; }
.head-actions { display: flex; gap: 8px; }
.hint { color: #606266; font-size: 13px; margin: 0 0 12px; }
.alert { margin-bottom: 16px; }
.yaml-view { margin: 0; max-height: 60vh; overflow: auto; padding: 12px; background: #f5f7fa; border-radius: 4px; font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 13px; line-height: 1.5; white-space: pre; }
</style>
