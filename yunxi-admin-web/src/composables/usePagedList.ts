import { computed, readonly, shallowRef, type Ref } from 'vue'
import { useAsyncResource } from './useAsyncResource'

/**
 * 探测式分页：后端查询接口只返回列表、无 total（管理审计 / 轨迹），以 limit+1 探测
 * 下一页可用性。页大小变更与筛选条件变化（watchKey）都会回到第 1 页。
 *
 * @param fetchPage 按(offset, limit)取一页数据的查询函数
 * @param empty 空结果占位
 * @param opts.enabled 为 false 时跳过请求（如租户未选）；watchKey 变化时自动重载
 */
export function usePagedList<T>(
  fetchPage: (offset: number, limit: number) => Promise<T[]>,
  empty: readonly T[],
  opts: { enabled?: () => boolean; watchKey?: () => string; pageSize?: number } = {},
) {
  const page = shallowRef(1)
  const pageSize = shallowRef(opts.pageSize ?? 50)

  const { data: raw, pending, error, reload } = useAsyncResource(
    () =>
      opts.enabled?.() === false
        ? Promise.resolve(empty)
        : fetchPage((page.value - 1) * pageSize.value, pageSize.value + 1),
    empty,
    {
      enabled: () => opts.enabled?.() !== false,
      watchKey: () => `${opts.watchKey?.() ?? ''}|${page.value}|${pageSize.value}`,
    },
  )

  /** 当前页数据（探测多取的 1 条已截掉）。 */
  const items = computed(() => raw.value.slice(0, pageSize.value)) as Ref<readonly T[]>
  /** 是否还有下一页（探测结果超出页大小）。 */
  const hasNext = computed(() => raw.value.length > pageSize.value)

  /** 跳页（1 起）；页变化经 useAsyncResource 的 watchKey 自动触发重载。 */
  function goTo(target: number) {
    if (target < 1 || target === page.value) return
    page.value = target
  }

  /** 调整页大小并回第 1 页。 */
  function setPageSize(size: number) {
    if (size === pageSize.value) return
    pageSize.value = size
    page.value = 1
  }

  /** 筛选条件变化后回第 1 页重查。 */
  function resetToFirst() {
    if (page.value !== 1) {
      page.value = 1
      return
    }
    void reload()
  }

  return {
    items,
    page,
    pageSize,
    hasNext: readonly(hasNext),
    pending,
    error: readonly(error),
    reload,
    goTo,
    setPageSize,
    resetToFirst,
  }
}
