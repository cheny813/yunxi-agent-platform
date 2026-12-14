<script setup lang="ts">
import { computed, onMounted, shallowRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/client'
import type { ModelCatalogView, ModelProbeResult, ModelCatalogUpsertRequest, ModelProviderWhitelistView } from '../api/types'

/** 模型目录管理：目录 CRUD + 连通性测试（真实最小调用）+ 掩码展示（响应绝不含明文 key）。 */

const entries = shallowRef<ModelCatalogView[]>([])
const providers = shallowRef<ModelProviderWhitelistView | null>(null)
const pending = shallowRef(false)
const error = shallowRef<string | null>(null)

const dialogOpen = shallowRef(false)
const saving = shallowRef(false)
const probing = shallowRef(false)
const probeResult = shallowRef<ModelProbeResult | null>(null)
const editing = shallowRef<string | null>(null)

const form = shallowRef<ModelCatalogUpsertRequest>(blankForm())

function blankForm(): ModelCatalogUpsertRequest {
  return {
    logicalName: '',
    provider: 'openai-compatible',
    modelName: '',
    baseUrl: '',
    baseUrlEnv: '',
    apiKey: '',
    apiKeyEnv: '',
    type: 'llm',
    costTier: 'standard',
    contextWindow: 32768,
  }
}

const isCustom = computed(
  () => Boolean(form.value.baseUrl) || Boolean(form.value.apiKey),
)

/** 连通性测试只适用于 OpenAI 兼容自定义端点：需 provider=openai-compatible 且显式 baseUrl。 */
const canProbe = computed(
  () =>
    form.value.provider === 'openai-compatible' &&
    Boolean(form.value.modelName.trim()) &&
    Boolean((form.value.baseUrl ?? '').trim()),
)

const hasEntries = computed(() => entries.value.length > 0)

async function reload() {
  pending.value = true
  error.value = null
  try {
    const [catalog, whitelist] = await Promise.all([
      adminApi.modelCatalog.list(),
      adminApi.modelCatalog.providers(),
    ])
    entries.value = catalog
    providers.value = whitelist
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : String(cause)
  } finally {
    pending.value = false
  }
}

onMounted(reload)

function openCreate() {
  editing.value = null
  form.value = blankForm()
  probeResult.value = null
  dialogOpen.value = true
}

function openEdit(row: ModelCatalogView) {
  editing.value = row.logicalName
  form.value = {
    logicalName: row.logicalName,
    provider: row.provider,
    modelName: row.modelName,
    baseUrl: row.baseUrl ?? '',
    baseUrlEnv: row.baseUrlEnv ?? '',
    apiKey: '',
    apiKeyEnv: row.apiKeyEnv ?? '',
    type: row.type,
    costTier: row.costTier,
    contextWindow: row.contextWindow,
  }
  probeResult.value = null
  dialogOpen.value = true
}

function validate(formValue: ModelCatalogUpsertRequest): string | null {
  if (!formValue.logicalName.trim()) return '逻辑名必填'
  if (!/^[A-Za-z0-9._-]+$/.test(formValue.logicalName)) return '逻辑名仅允许字母/数字/点/下划线/连字符'
  if (!formValue.modelName.trim()) return '模型名必填'
  // openai-compatible 是自定义条目标记：运行期翻译为组合身份（显式端点+密钥随身份走）。
  // 环境变量来源条目按 provider:model 直传框架，须使用框架已注册的 provider（如 openai）。
  if (formValue.provider === 'openai-compatible' && !formValue.baseUrl && !formValue.apiKey) {
    return 'openai-compatible 仅用于自定义端点条目（需 baseUrl 或 apiKey）；环境变量来源请选框架 provider（如 openai）'
  }
  if (formValue.apiKey && formValue.apiKeyEnv) return 'apiKey 与 apiKeyEnv 二选一'
  if (formValue.baseUrl && formValue.baseUrlEnv) return 'baseUrl 与 baseUrlEnv 二选一'
  if ((formValue.baseUrl || formValue.apiKey) && formValue.provider !== 'openai-compatible') {
    return '自定义条目（baseUrl/apiKey 非空）仅支持 openai-compatible'
  }
  if (formValue.contextWindow < 0) return '上下文窗口不得为负'
  return null
}

async function onSave() {
  const problem = validate(form.value)
  if (problem) {
    ElMessage.warning(problem)
    return
  }
  saving.value = true
  try {
    await adminApi.modelCatalog.save(form.value)
    dialogOpen.value = false
    ElMessage.success('已保存，配置变更经失效广播热生效')
    await reload()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    saving.value = false
  }
}

async function onProbe() {
  if (!canProbe.value) {
    ElMessage.warning(
      '连通性测试仅适用于 OpenAI 兼容自定义端点（provider=openai-compatible 且填写 baseUrl）；本地 / 环境变量密钥条目由 provider 默认端点决定，无法单独探测',
    )
    return
  }
  probing.value = true
  probeResult.value = null
  try {
    probeResult.value = await adminApi.modelCatalog.probe({
      modelName: form.value.modelName,
      baseUrl: form.value.baseUrl ?? '',
      apiKey: form.value.apiKey || null,
      provider: form.value.provider,
    })
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    probing.value = false
  }
}

async function onRemove(row: ModelCatalogView) {
  try {
    await ElMessageBox.confirm(
      `删除模型目录条目 ${row.logicalName}？被租户绑定的条目会被服务端拒绝。`,
      '确认删除',
      { type: 'error' },
    )
    await adminApi.modelCatalog.remove(row.logicalName)
    ElMessage.success('已删除')
    await reload()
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
      <h2>模型目录</h2>
      <div class="head-actions">
        <el-button @click="reload">刷新</el-button>
        <el-button type="primary" @click="openCreate">新增条目</el-button>
      </div>
    </div>

    <p class="hint">
      目录是模型配置的唯一真相源：保存经连通性校验（真实最小调用），变更经失效广播热生效；
      端点来源走显式地址（baseUrl）或环境变量名（baseUrlEnv）二选一，
      密钥走明文（apiKey）或环境变量（apiKeyEnv）二选一，页面展示一律掩码。
    </p>

    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <div v-if="providers" class="provider-panel">
      <span class="provider-title">可用 Provider（启动期白名单，只读）</span>
      <div class="provider-tags">
        <el-tag v-for="id in providers.allowedProviderIds" :key="id" size="small" effect="plain" class="provider-tag">
          {{ id }}
        </el-tag>
        <span v-if="!providers.allowedProviderIds.length" class="muted">暂无可用 Provider</span>
      </div>
      <span class="provider-hint">目录条目的 Provider 只能引用上述 id；HTTP 提交类名 / 反射加载 / 未知 id 会被服务端拒绝。SPI 来源：{{ providers.spiProviderIds.join('、') || '无' }}。</span>
    </div>

    <el-empty v-if="!hasEntries && !pending" description="尚无模型目录条目" />

    <el-table v-else :data="entries" v-loading="pending" stripe>
      <el-table-column prop="logicalName" label="逻辑名" min-width="140" />
      <el-table-column prop="provider" label="Provider" min-width="140" />
      <el-table-column prop="modelName" label="模型名" min-width="160" />
      <el-table-column label="端点 / 密钥" min-width="220">
        <template #default="{ row }">
          <span v-if="row.baseUrl">{{ row.baseUrl }}</span>
          <span v-else-if="row.baseUrlEnv">env:{{ row.baseUrlEnv }}</span>
          <span v-else class="muted">provider 默认端点</span>
          <span v-if="row.maskedApiKey"> · {{ row.maskedApiKey }}</span>
          <span v-else-if="row.apiKeyEnv"> · env:{{ row.apiKeyEnv }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="type" label="用途" width="100" />
      <el-table-column prop="costTier" label="成本档" width="90" />
      <el-table-column prop="contextWindow" label="上下文窗口" width="110" />
      <el-table-column label="操作" width="150">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" @click="onRemove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog
      draggable
      v-model="dialogOpen"
      :title="editing ? `编辑条目 · ${editing}` : '新增模型目录条目'"
      width="640px"
    >
      <el-form label-width="120px">
        <el-form-item label="逻辑名" required>
          <el-input
            v-model="form.logicalName"
            :disabled="editing !== null"
            placeholder="如 flash（字母/数字/点/下划线/连字符）"
          />
        </el-form-item>
        <el-form-item label="Provider" required>
          <el-input v-model="form.provider" :disabled="isCustom" />
        </el-form-item>
        <el-form-item label="模型名" required>
          <el-input v-model="form.modelName" placeholder="如 qwen3.8-flash" />
        </el-form-item>
        <el-form-item label="Base URL">
          <el-input v-model="form.baseUrl" placeholder="OpenAI 兼容端点，如 https://.../v1" />
        </el-form-item>
        <el-form-item label="端点环境变量">
          <el-input
            v-model="form.baseUrlEnv"
            placeholder="如 OPENAI_BASE_URL（与 Base URL 二选一，留空走 provider 默认端点）"
          />
        </el-form-item>
        <el-form-item label="API Key">
          <el-input
            v-model="form.apiKey"
            type="password"
            show-password
            :placeholder="editing ? '留空保持原 key 不变' : '明文仅随保存提交一次，之后只显示掩码'"
          />
        </el-form-item>
        <el-form-item label="Key 环境变量">
          <el-input v-model="form.apiKeyEnv" placeholder="如 DASHSCOPE_API_KEY（与明文二选一）" />
        </el-form-item>
        <el-form-item label="用途类型" required>
          <el-select v-model="form.type" style="width: 180px">
            <el-option label="llm（对话）" value="llm" />
            <el-option label="decision（决策）" value="decision" />
            <el-option label="embedding（矢量）" value="embedding" />
          </el-select>
        </el-form-item>
        <el-form-item label="成本档">
          <el-select v-model="form.costTier" style="width: 180px">
            <el-option label="cheap" value="cheap" />
            <el-option label="standard" value="standard" />
            <el-option label="premium" value="premium" />
          </el-select>
        </el-form-item>
        <el-form-item label="上下文窗口">
          <el-input-number v-model="form.contextWindow" :min="0" :step="1024" />
        </el-form-item>
      </el-form>

      <p class="probe-hint">
        连通性测试仅适用于 OpenAI 兼容自定义端点（provider=openai-compatible 且填写 baseUrl）：
        对候选端点发起真实最小调用。本地 provider 与环境变量密钥条目由 provider 默认端点决定，不做单独探测。
      </p>

      <div v-if="probeResult" class="probe-result">
        <el-alert
          :title="probeResult.ok ? `连通正常（${probeResult.latencyMs}ms）` : `连通失败：${probeResult.error}`"
          :type="probeResult.ok ? 'success' : 'error'"
          show-icon
          :closable="false"
        />
      </div>

      <template #footer>
        <el-tooltip
          :disabled="canProbe"
          content="仅 OpenAI 兼容自定义端点（provider=openai-compatible + baseUrl）可做连通性测试"
          placement="top"
        >
          <span>
            <el-button :loading="probing" :disabled="!canProbe" @click="onProbe">连通性测试</el-button>
          </span>
        </el-tooltip>
        <el-button @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onSave">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.muted { color: var(--yunxi-muted); }
.provider-panel { margin-bottom: 16px; padding: 12px 14px; border: 1px solid var(--yunxi-line); border-radius: var(--yunxi-radius); background: var(--yunxi-surface); }
.provider-title { display: block; font-size: 13px; font-weight: 600; margin-bottom: 8px; }
.provider-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.provider-tag { font-family: ui-monospace, monospace; }
.provider-hint { color: var(--yunxi-muted); font-size: 12px; }
.probe-result { margin-bottom: 8px; }
.probe-hint { color: var(--yunxi-muted); font-size: 12px; margin: 0 0 8px; }
</style>
