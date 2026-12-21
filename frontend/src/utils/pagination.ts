import type { PageResult } from '@/api/types'

export interface PageLoadOutcome<T> {
  result: PageResult<T>
  resolvedPage: number
  fellBack: boolean
}

/**
 * 统一分页加载与超界空页回退（修复 10.18）。
 *
 * 当删除末页唯一记录或并发删除导致当前页为空但总数仍大于 0 时，
 * 自动回退至最后一有效页（totalPages）重新请求一次，避免停留在空页并丢失分页器。
 */
export async function fetchPageWithFallback<T>(
  requestedPage: number,
  fetcher: (page: number) => Promise<PageResult<T>>,
): Promise<PageLoadOutcome<T>> {
  const safeRequestedPage = Math.max(Math.trunc(requestedPage) || 1, 1)
  const initial = await fetcher(safeRequestedPage)

  if (
    initial.items.length === 0 &&
    initial.total > 0 &&
    initial.totalPages > 0 &&
    safeRequestedPage > initial.totalPages
  ) {
    const fallbackPage = initial.totalPages
    const recovered = await fetcher(fallbackPage)
    const resolvedPage = recovered.total === 0 ? 1 : fallbackPage
    return { result: recovered, resolvedPage, fellBack: true }
  }

  const resolvedPage = initial.total === 0 ? 1 : safeRequestedPage
  return { result: initial, resolvedPage, fellBack: false }
}
