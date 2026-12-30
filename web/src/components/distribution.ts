import { localInWorkspace } from '../api/time'
import type { ChannelReceipt, ReleaseView } from '../types/api'

/** 记录按清单或工作空间自己的时区展示，去掉表单时间中的分隔符。 */
export function distributionTime(value: string, zone: string) {
  return value ? localInWorkspace(value, zone || 'UTC').slice(0, 16).replace('T', ' ') : ''
}

/** 只统计当前修订的匹配回执。接口按创建时间和 ID 倒序，首条就是开放校验采用的结论。 */
export function channelItems(release: ReleaseView) {
  const histories = new Map<string, ChannelReceipt[]>()
  for (const receipt of release.receipts) {
    if (receipt.releaseRevisionId !== release.revision.id) continue
    const records = histories.get(receipt.releaseItemId) ?? []
    records.push(receipt)
    histories.set(receipt.releaseItemId, records)
  }
  return release.items.map(item => {
    const records = (histories.get(item.id) ?? []).filter(row => row.assetVersionId === item.assetVersionId)
    return { item, records, latest: records[0], status: records[0]?.status ?? 'PENDING' }
  })
}

/** 仅对同一次未确认的提交复用幂等键，内容改变或成功后重新生成。 */
export function requestKeyForSubmission() {
  let previous = ''
  let key = ''
  return {
    /** 同一份内容超时重试时沿用旧键。 */
    forBody(value: object) {
      const body = JSON.stringify(value)
      if (!key || body !== previous) {
        previous = body
        key = crypto.randomUUID()
      }
      return key
    },
    /** 确认成功后允许再次提交相同内容。 */
    clear() {
      previous = ''
      key = ''
    },
  }
}

/** 多字段检索只使用当前角色已获授权的数据。 */
export function matchesText(keyword: string, ...fields: string[]) {
  const query = keyword.trim().toLowerCase()
  return !query || fields.some(value => value?.toLowerCase().includes(query))
}

export const receiptLabels = { PENDING: '待核验', VERIFIED: '已核验', REJECTED: '核验拒绝' }
