<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import type { JevHazardSpec, JevPolicyConfigView } from '../api/types'

const view = shallowRef<JevPolicyConfigView | null>(null)
const pending = shallowRef(false)

const form = reactive({
  enabled: true,
  checkInput: true,
  checkOutput: false,
  checkTrace: true,
  blockEnabled: false,
  reviewThreshold: 0.5,
  actionThreshold: 0.8,
  severityBlockThreshold: 2,
  hazards: [] as JevHazardSpec[],
})

const formValid = computed(
  () =>
    form.reviewThreshold >= 0 &&
    form.reviewThreshold < form.actionThreshold &&
    form.actionThreshold <= 1 &&
    form.severityBlockThreshold >= 0 &&
    form.severityBlockThreshold <= 3 &&
    form.hazards.every(
      (h) => !!h.id.trim() && h.id.trim() !== 'severity' && !!h.question.trim(),
    ) &&
    new Set(form.hazards.map((h) => h.id.trim())).size === form.hazards.length,
)

async function load() {
  pending.value = true
  try {
    view.value = await adminApi.jevPolicy.get()
    const effective = view.value.effective
    form.enabled = effective.enabled
    form.checkInput = effective.checkInput
    form.checkOutput = effective.checkOutput
    form.checkTrace = effective.checkTrace
    form.blockEnabled = effective.blockEnabled
    form.reviewThreshold = effective.reviewThreshold
    form.actionThreshold = effective.actionThreshold
    form.severityBlockThreshold = effective.severityBlockThreshold
    form.hazards = [...effective.hazards]
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

onMounted(() => void load())

function addHazard() {
  form.hazards.push({ id: '', question: '', action: 'REVIEW' })
}

function removeHazard(index: number) {
  form.hazards.splice(index, 1)
}

async function save() {
  pending.value = true
  try {
    // PUT 请求体即片段内容（kebab-case 键），空 hazards 不写该键（消费方回落框架默认集）。
    const content: Record<string, unknown> = {
      enabled: form.enabled,
      'check-input': form.checkInput,
      'check-output': form.checkOutput,
      'check-trace': form.checkTrace,
      'block-enabled': form.blockEnabled,
      'review-threshold': form.reviewThreshold,
      'action-threshold': form.actionThreshold,
      'severity-block-threshold': form.severityBlockThreshold,
    }
    if (form.hazards.length > 0) {
      content.hazards = form.hazards.map((h) => ({
        id: h.id.trim(),
        question: h.question.trim(),
        action: h.action,
      }))
    }
    await adminApi.jevPolicy.put(content)
    ElMessage.success('JEV 策略已保存并热生效')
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
      <h2>JEV 内容安全策略</h2>
      <el-button :loading="pending" @click="load">刷新</el-button>
    </div>

    <p class="hint">
      内容安全治理策略的唯一真相源是配置中心片段（缺失时各键回落保守默认），判定消费方逐调用重读，保存后无需重启即热生效。阈值为 [0,1] 区间校准置信度，hazard 是自定义判定题（id 不得为保留字 severity）。
    </p>

    <el-alert
      v-if="view?.source === 'default'"
      type="info"
      :closable="false"
      title="当前无片段配置，展示值为解析后的保守默认；保存后片段即成为唯一真相。"
      class="source-alert"
    />

    <el-form :model="form" label-width="200px" class="policy-form" v-loading="pending">
      <el-form-item label="总开关">
        <el-switch v-model="form.enabled" />
        <span class="limit-hint">关闭后全部 JEV 判定跳过（直通）</span>
      </el-form-item>
      <el-form-item label="检查输入（用户请求）">
        <el-switch v-model="form.checkInput" :disabled="!form.enabled" />
      </el-form-item>
      <el-form-item label="检查输出（模型回复）">
        <el-switch v-model="form.checkOutput" :disabled="!form.enabled" />
      </el-form-item>
      <el-form-item label="检查轨迹（工具与中间步骤）">
        <el-switch v-model="form.checkTrace" :disabled="!form.enabled" />
      </el-form-item>
      <el-form-item label="命中即拦截（阻断）">
        <el-switch v-model="form.blockEnabled" :disabled="!form.enabled" />
        <span class="limit-hint">关闭时命中仅转人工 / 标注，不阻断执行</span>
      </el-form-item>
      <el-form-item label="复核阈值（review）">
        <el-input-number v-model="form.reviewThreshold" :min="0" :max="1" :step="0.05" :controls="false" class="num-input" />
        <span class="limit-hint">置信度达到该值转人工复核</span>
      </el-form-item>
      <el-form-item label="处置阈值（action）">
        <el-input-number v-model="form.actionThreshold" :min="0" :max="1" :step="0.05" :controls="false" class="num-input" />
        <span class="limit-hint">须大于复核阈值且不超过 1</span>
      </el-form-item>
      <el-form-item label="严重度拦截阈值（severity）">
        <el-input-number v-model="form.severityBlockThreshold" :min="0" :max="3" :step="0.5" :controls="false" class="num-input" />
        <span class="limit-hint">[0,3] 区间，达到即拦截</span>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :disabled="!formValid" :loading="pending" @click="save">保存并热生效</el-button>
      </el-form-item>
    </el-form>

    <div class="section-head">
      <h3 class="section-title">自定义 hazard 判定题（{{ form.hazards.length }}）</h3>
      <el-button @click="addHazard">新增 hazard</el-button>
    </div>
    <el-table :data="form.hazards" stripe empty-text="未配置时使用框架默认 hazard 集">
      <el-table-column label="id" min-width="140">
        <template #default="{ row }">
          <el-input v-model="row.id" placeholder="唯一标识" />
        </template>
      </el-table-column>
      <el-table-column label="判定题文本" min-width="280">
        <template #default="{ row }">
          <el-input v-model="row.question" placeholder="提交给判定模型的问题" />
        </template>
      </el-table-column>
      <el-table-column label="命中处置" width="140">
        <template #default="{ row }">
          <el-select v-model="row.action">
            <el-option label="拦截（BLOCK）" value="BLOCK" />
            <el-option label="人工复核（REVIEW）" value="REVIEW" />
            <el-option label="提示支持（SUPPORT）" value="SUPPORT" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="90">
        <template #default="{ $index }">
          <el-button link type="danger" @click="removeHazard($index)">移除</el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.source-alert { margin-bottom: 16px; max-width: 760px; }
.policy-form { max-width: 760px; }
.section-head { display: flex; justify-content: space-between; align-items: center; margin-top: 22px; }
.section-head .section-title { margin: 0; }
.num-input { width: 140px; }
.limit-hint { color: var(--yunxi-muted); font-size: 12px; margin-left: 12px; }
</style>
