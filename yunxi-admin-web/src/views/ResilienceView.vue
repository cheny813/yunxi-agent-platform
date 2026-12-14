<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import type { ResilienceConfigView, ResilienceThresholds } from '../api/types'

const view = shallowRef<ResilienceConfigView | null>(null)
const pending = shallowRef(false)

const form = reactive<ResilienceThresholds>({
  slidingWindowSize: 100,
  failureRateThreshold: 50,
  limitForPeriod: 100,
  limitRefreshSeconds: 1,
  waitOpenSeconds: 30,
})

const formValid = computed(
  () =>
    form.slidingWindowSize >= 1 &&
    form.failureRateThreshold >= 1 &&
    form.failureRateThreshold <= 100 &&
    form.limitForPeriod >= 1 &&
    form.limitRefreshSeconds >= 1 &&
    form.waitOpenSeconds >= 0,
)

async function load() {
  pending.value = true
  try {
    view.value = await adminApi.resilience.get()
    const source = view.value.configured ?? view.value.effective
    Object.assign(form, source)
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
    await adminApi.resilience.put({ ...form })
    ElMessage.success('韧性阈值已保存并热生效')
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
      <h2>韧性阈值</h2>
      <el-button :loading="pending" @click="load">刷新</el-button>
    </div>

    <p class="hint">
      限流与熔断阈值的唯一真相源是配置中心片段（缺失时回落 application.yml 装配默认），保存后经跨实例失效广播驱动全部实例热生效，无需重启。模型调用与工具执行的熔断 / 限流判定逐调用读取当前值。
    </p>

    <el-alert
      v-if="view?.source === 'fallback'"
      type="info"
      :closable="false"
      title="当前无片段配置，展示值为 application.yml 装配默认；保存后片段即成为唯一真相。"
      class="source-alert"
    />

    <el-form :model="form" label-width="180px" class="thresholds-form" v-loading="pending">
      <el-form-item label="滑动窗口大小">
        <el-input-number v-model="form.slidingWindowSize" :min="1" :controls="false" class="num-input" />
        <span class="limit-hint">熔断统计的调用样本数</span>
      </el-form-item>
      <el-form-item label="失败率阈值（%）">
        <el-input-number v-model="form.failureRateThreshold" :min="1" :max="100" :controls="false" class="num-input" />
        <span class="limit-hint">窗口内失败率超过该值即打开熔断</span>
      </el-form-item>
      <el-form-item label="限流周期内配额">
        <el-input-number v-model="form.limitForPeriod" :min="1" :controls="false" class="num-input" />
        <span class="limit-hint">每个刷新周期允许的最大调用数</span>
      </el-form-item>
      <el-form-item label="限流刷新周期（秒）">
        <el-input-number v-model="form.limitRefreshSeconds" :min="1" :controls="false" class="num-input" />
      </el-form-item>
      <el-form-item label="熔断开启等待（秒）">
        <el-input-number v-model="form.waitOpenSeconds" :min="0" :controls="false" class="num-input" />
        <span class="limit-hint">熔断打开后等待该时长再尝试放行探测</span>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :disabled="!formValid" :loading="pending" @click="save">保存并热生效</el-button>
      </el-form-item>
    </el-form>

    <template v-if="view">
      <h3 class="section-title">当前生效值</h3>
      <el-descriptions :column="5" border size="small">
        <el-descriptions-item label="滑动窗口">{{ view.effective.slidingWindowSize }}</el-descriptions-item>
        <el-descriptions-item label="失败率阈值">{{ view.effective.failureRateThreshold }}%</el-descriptions-item>
        <el-descriptions-item label="限流配额">{{ view.effective.limitForPeriod }}</el-descriptions-item>
        <el-descriptions-item label="刷新周期">{{ view.effective.limitRefreshSeconds }}s</el-descriptions-item>
        <el-descriptions-item label="开启等待">{{ view.effective.waitOpenSeconds }}s</el-descriptions-item>
      </el-descriptions>
    </template>
  </div>
</template>

<style scoped>
.source-alert { margin-bottom: 16px; max-width: 720px; }
.thresholds-form { max-width: 680px; }
.section-title { margin: 22px 0 10px; }
.num-input { width: 160px; }
.limit-hint { color: var(--yunxi-muted); font-size: 12px; margin-left: 12px; }
</style>
