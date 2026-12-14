<script setup lang="ts">
import { onMounted, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import type { BootstrapConfigView } from '../api/types'

const view = shallowRef<BootstrapConfigView | null>(null)
const pending = shallowRef(false)
const expanded = ref<string[]>([])

async function load() {
  pending.value = true
  try {
    view.value = await adminApi.bootstrapConfig.get()
    // 默认全部展开
    expanded.value = view.value.groups.map((group) => group.title)
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

onMounted(() => void load())

function sourceLabel(source: string): string {
  return source === 'environment' ? '环境变量' : '片段默认'
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>部署配置</h2>
      <el-button :loading="pending" @click="load">刷新</el-button>
    </div>

    <p class="hint">
      连接参数、身份模式、集群形态等引导期配置的当前生效值（只读）。这类配置是平台启动期依赖（PostgreSQL
      更是配置中心自身的依赖），不支持管理端热改；修改须落在部署配置（环境变量或
      config/*.yml 片段）中并重启生效。密码、密钥类值一律掩码，不回显明文。
    </p>

    <el-alert type="info" :closable="false" :title="view?.note ?? '加载中…'" class="note-alert" v-if="view" />

    <el-collapse v-model="expanded" v-loading="pending">
      <el-collapse-item v-for="group in view?.groups ?? []" :key="group.title" :name="group.title">
        <template #title><span class="group-title">{{ group.title }}</span></template>
        <el-table :data="group.items" stripe size="small">
          <el-table-column prop="label" label="配置项" min-width="180" />
          <el-table-column prop="key" label="键" min-width="240" show-overflow-tooltip />
          <el-table-column label="生效值" min-width="280">
            <template #default="{ row }">
              <span :class="{ 'masked-value': row.masked }">{{ row.value }}</span>
            </template>
          </el-table-column>
          <el-table-column label="来源" width="120">
            <template #default="{ row }">
              <el-tag :type="row.source === 'environment' ? 'warning' : 'info'" size="small" effect="plain">
                {{ sourceLabel(row.source) }}
              </el-tag>
            </template>
          </el-table-column>
        </el-table>
      </el-collapse-item>
    </el-collapse>
  </div>
</template>

<style scoped>
.note-alert { margin-bottom: 16px; max-width: 820px; }
.group-title { font-weight: 600; }
.masked-value { color: var(--yunxi-muted); letter-spacing: 2px; }
</style>
