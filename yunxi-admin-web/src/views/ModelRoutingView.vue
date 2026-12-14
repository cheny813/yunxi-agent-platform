<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import type { ModelCatalogItem, ModelRoutingConfigView } from '../api/types'

const CATEGORIES = [
  { key: 'llm', label: '对话/推理主模型（llm）' },
  { key: 'decision', label: '决策模型（decision）' },
  { key: 'embedding', label: '向量模型（embedding）' },
] as const

const view = shallowRef<ModelRoutingConfigView | null>(null)
const pending = shallowRef(false)

const defaultsForm = reactive<Record<string, string>>({})

function catalogFor(type: string): ModelCatalogItem[] {
  return view.value?.catalog.filter((item) => item.type === type) ?? []
}

const formValid = computed(() =>
  CATEGORIES.every(({ key }) => {
    const value = defaultsForm[key]
    return !!value && catalogFor(key).some((item) => item.logicalName === value)
  }),
)

async function load() {
  pending.value = true
  try {
    view.value = await adminApi.modelRouting.get()
    for (const { key } of CATEGORIES) {
      defaultsForm[key] = view.value.defaults[key] ?? ''
    }
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

onMounted(() => void load())

async function save() {
  pending.value = true
  try {
    const payload: Record<string, string> = {}
    for (const { key } of CATEGORIES) {
      payload[key] = defaultsForm[key]
    }
    await adminApi.modelRouting.put(payload)
    ElMessage.success('模型默认路由已保存并热生效')
    await load()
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
      <h2>模型路由默认值</h2>
      <el-button :loading="pending" @click="load">刷新</el-button>
    </div>

    <p class="hint">
      默认模型分类（defaults）的唯一真相源是配置中心片段（缺失时回落 application.yml 装配默认），保存后经跨实例失效广播热生效。值必须来自模型目录且 type 与分类一致，服务端校验不通过即 400 不落库。
    </p>

    <el-alert
      v-if="view?.source === 'fallback'"
      type="info"
      :closable="false"
      title="当前无片段配置，展示值为 application.yml 装配默认；保存后片段即成为唯一真相。"
      class="source-alert"
    />

    <el-form label-width="220px" class="routing-form" v-loading="pending">
      <el-form-item
        v-for="{ key, label } in CATEGORIES"
        :key="key"
        :label="label"
        required
      >
        <el-select v-model="defaultsForm[key]" placeholder="从模型目录选择" class="model-select">
          <el-option
            v-for="item in catalogFor(key)"
            :key="item.logicalName"
            :label="item.logicalName"
            :value="item.logicalName"
          />
        </el-select>
        <span v-if="catalogFor(key).length === 0" class="limit-hint">
          目录中暂无 type={{ key }} 条目，请先到「模型目录」页维护
        </span>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :disabled="!formValid" :loading="pending" @click="save">保存并热生效</el-button>
      </el-form-item>
    </el-form>

    <template v-if="view">
      <h3 class="section-title">自动选型精排（auto.fine-ranking，只读）</h3>
      <p class="hint">
        精排通道是启动期 bean 结构选择（精排器构造期持有判定客户端 / 模型实例），调整需改配置并重启，不在本页热改。
      </p>
      <el-descriptions :column="3" border size="small">
        <el-descriptions-item label="启用">
          <el-tag :type="view.auto.enabled ? 'success' : 'info'" size="small">
            {{ view.auto.enabled ? '已启用' : '未启用' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="通道 impl">{{ view.auto.impl }}</el-descriptions-item>
        <el-descriptions-item label="模型 id">{{ view.auto.modelId || '—' }}</el-descriptions-item>
      </el-descriptions>

      <h3 class="section-title">模型目录（{{ view.catalog.length }}）</h3>
      <el-table :data="view.catalog" stripe empty-text="目录为空，请到「模型目录」页维护">
        <el-table-column prop="logicalName" label="逻辑名" min-width="200" />
        <el-table-column prop="type" label="type" width="140" />
      </el-table>
    </template>
  </div>
</template>

<style scoped>
.source-alert { margin-bottom: 16px; max-width: 760px; }
.routing-form { max-width: 720px; }
.section-title { margin: 22px 0 10px; }
.model-select { width: 280px; }
.limit-hint { color: var(--yunxi-muted); font-size: 12px; margin-left: 12px; }
</style>
