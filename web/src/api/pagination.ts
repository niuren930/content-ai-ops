import type { PageResult } from '../types/api'

/** 支持分页的列表接口每页最多读取 100 条。 */
export const pageSize = 100

/** 汇总当前授权范围内的分页记录，切换查询后停止翻页，重复页不再继续请求。 */
export async function collectPages<T>(
  read: (page: number, size: number) => Promise<PageResult<T>>,
  key: (item: T) => string,
  current: () => boolean = () => true,
  initial?: T[],
) {
  const items = new Map(initial?.map(item => [key(item), item]))
  for (let page = initial ? 1 : 0; current(); page++) {
    const result = await read(page, pageSize)
    if (!current()) break
    const previous = items.size
    for (const item of result.items) items.set(key(item), item)
    if (!result.hasMore || previous === items.size) break
  }
  return [...items.values()]
}
