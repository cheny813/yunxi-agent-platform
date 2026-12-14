<script setup lang="ts">
import { computed } from 'vue'

/**
 * 分页条公共组件：统一三个查询页（审计 / 轨迹 / 调度执行记录）的翻页交互。
 *
 * <p>两种模式：
 * <ul>
 *   <li>精确模式：后端返回 total（如调度执行记录），显示「共 N 条」并支持页码跳转；</li>
 *   <li>探测模式：后端无 total（审计 / 轨迹），只提供上一页 / 下一页，由调用方以
 *       limit+1 探测给出 hasNext。</li>
 * </ul>
 */
const props = defineProps<{
  /** 当前页（1 起）。 */
  page: number
  pageSize: number
  /** 精确模式的后端总数；缺省走探测模式。 */
  total?: number
  /** 探测模式的下一页可用性。 */
  hasNext?: boolean
  pending?: boolean
}>()

const emit = defineEmits<{
  change: [page: number]
}>()

const mode = computed(() => (props.total === undefined ? 'probe' : 'exact'))
const totalPages = computed(() =>
  props.total === undefined ? props.page + (props.hasNext ? 1 : 0) : Math.max(1, Math.ceil(props.total / props.pageSize)),
)
const hasPrev = computed(() => props.page > 1)
const canNext = computed(() =>
  props.total === undefined ? !!props.hasNext : props.page < totalPages.value,
)
const pageLabel = computed(() =>
  props.total === undefined ? `第 ${props.page} 页` : `第 ${props.page} / ${totalPages.value} 页`,
)

function go(delta: number) {
  const target = props.page + delta
  if (target < 1 || target > totalPages.value || props.pending) return
  emit('change', target)
}
</script>

<template>
  <div class="pager" v-loading="false">
    <el-button size="small" :disabled="!hasPrev || pending" @click="go(-1)">上一页</el-button>
    <span class="pager-label">{{ pageLabel }}</span>
    <el-button size="small" :disabled="!canNext || pending" @click="go(1)">下一页</el-button>
    <span v-if="mode === 'exact'" class="pager-total">共 {{ total }} 条</span>
    <span v-else class="pager-total">继续点「下一页」加载更多</span>
  </div>
</template>

<style scoped>
.pager {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
.pager-label {
  color: var(--yunxi-muted);
  font-size: 13px;
}
.pager-total {
  color: var(--yunxi-muted);
  font-size: 12px;
}
</style>
