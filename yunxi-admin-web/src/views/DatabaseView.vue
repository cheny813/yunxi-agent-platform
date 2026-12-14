<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import type { DatabaseStats, PoolConfigView, PoolRuntimeStats, PoolTuningView } from '../api/types'

const stats = shallowRef<DatabaseStats | null>(null)
const poolConfig = shallowRef<PoolConfigView | null>(null)
const pending = shallowRef(false)
let timer: number | undefined

async function load() {
  pending.value = true
  try {
    const [s, p] = await Promise.all([adminApi.database.stats(), adminApi.database.pools()])
    stats.value = s
    poolConfig.value = p
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

onMounted(() => {
  void load()
  timer = window.setInterval(() => void load(), 10000)
})
onUnmounted(() => window.clearInterval(timer))

function tuningFor(poolName: string): PoolTuningView | undefined {
  return poolConfig.value?.pools.find((p) => p.poolName === poolName)
}

// ---- 调参对话框 ----
const dialogOpen = shallowRef(false)
const form = reactive({ poolName: '', maximumPoolSize: 10, minimumIdle: 2 })
const formValid = computed(
  () => form.minimumIdle >= 0 && form.minimumIdle <= form.maximumPoolSize && form.maximumPoolSize >= 1,
)

function openTuning(row: PoolRuntimeStats) {
  const configured = tuningFor(row.poolName)
  form.poolName = row.poolName
  form.maximumPoolSize = configured?.configuredMaximumPoolSize ?? row.maximumPoolSize
  form.minimumIdle = configured?.configuredMinimumIdle ?? row.minimumIdle
  dialogOpen.value = true
}

async function submitTuning() {
  pending.value = true
  try {
    await adminApi.database.putPool(form.poolName, {
      maximumPoolSize: form.maximumPoolSize,
      minimumIdle: form.minimumIdle,
    })
    dialogOpen.value = false
    ElMessage.success('池参数已保存并热生效')
    await load()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

// ---- 数据库侧统计展示（对象时展开，'unavailable' 时降级提示）----
const databaseRows = computed<{ key: string; value: string }[]>(() => {
  const db = stats.value?.database
  if (!db || typeof db === 'string') return []
  const rows: { key: string; value: string }[] = []
  for (const [key, value] of Object.entries(db)) {
    if (key === 'connectionsByState' || key === 'connectionsByDatabase') {
      const map = value as Record<string, number>
      rows.push({ key, value: Object.entries(map).map(([k, v]) => `${k}=${v}`).join('，') || '—' })
    } else {
      rows.push({ key, value: String(value) })
    }
  }
  return rows
})
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>数据库连接池</h2>
      <el-button :loading="pending" @click="load">刷新</el-button>
    </div>

    <p class="hint">
      连接池运行态每 10 秒自动刷新；池参数经配置中心片段持久化并广播到全部实例热生效（本页保存后本实例立即应用）。数据库侧统计为只读采集（PostgreSQL），不可用时降级展示。
    </p>

    <h3 class="section-title">连接池运行态</h3>
    <el-table :data="stats?.pools ?? []" v-loading="pending" stripe empty-text="暂无受管连接池">
      <el-table-column prop="poolName" label="池名" min-width="160" />
      <el-table-column prop="activeConnections" label="活跃连接" width="100" />
      <el-table-column prop="idleConnections" label="空闲连接" width="100" />
      <el-table-column prop="totalConnections" label="总连接" width="90" />
      <el-table-column prop="threadsAwaitingConnection" label="等待线程" width="100" />
      <el-table-column label="生效参数（max / minIdle）" min-width="160">
        <template #default="{ row }">{{ row.maximumPoolSize }} / {{ row.minimumIdle }}</template>
      </el-table-column>
      <el-table-column label="操作" width="110">
        <template #default="{ row }">
          <el-button link type="primary" @click="openTuning(row)">调整参数</el-button>
        </template>
      </el-table-column>
    </el-table>

    <h3 class="section-title">池参数现状</h3>
    <el-table :data="poolConfig?.pools ?? []" stripe empty-text="暂无数据">
      <el-table-column prop="poolName" label="池名" min-width="160" />
      <el-table-column label="配置值（片段）" min-width="150">
        <template #default="{ row }">
          {{ row.configuredMaximumPoolSize ?? '—' }} / {{ row.configuredMinimumIdle ?? '—' }}
        </template>
      </el-table-column>
      <el-table-column label="生效值" min-width="150">
        <template #default="{ row }">
          {{ row.effectiveMaximumPoolSize }} / {{ row.effectiveMinimumIdle }}
        </template>
      </el-table-column>
    </el-table>

    <h3 class="section-title">数据库侧统计</h3>
    <el-alert
      v-if="stats?.database === 'unavailable'"
      type="info"
      :closable="false"
      title="数据库侧统计不可用（非 PostgreSQL 或查询失败），已降级"
    />
    <el-table v-else :data="databaseRows" stripe empty-text="暂无数据">
      <el-table-column prop="key" label="指标" min-width="200" />
      <el-table-column prop="value" label="值" min-width="300" />
    </el-table>

    <el-dialog draggable v-model="dialogOpen" :title="`调整池参数：${form.poolName}`" width="480px">
      <el-form label-width="160px">
        <el-form-item label="最大连接数" required>
          <el-input-number v-model="form.maximumPoolSize" :min="1" :controls="false" class="num-input" />
        </el-form-item>
        <el-form-item label="最小空闲连接数" required>
          <el-input-number v-model="form.minimumIdle" :min="0" :controls="false" class="num-input" />
        </el-form-item>
        <el-form-item>
          <span class="limit-hint">minimumIdle 不得超过 maximumPoolSize</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!formValid" :loading="pending" @click="submitTuning">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.section-title { margin: 22px 0 10px; }
.num-input { width: 160px; }
.limit-hint { color: var(--yunxi-muted); font-size: 12px; }
</style>
