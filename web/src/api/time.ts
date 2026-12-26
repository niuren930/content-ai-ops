/** 工作空间本地时间与 UTC 的转换；遇到不存在或重复的夏令时时刻明确拒绝。 */
function partsAt(date: Date, timeZone: string) {
  const parts = new Intl.DateTimeFormat('en-GB', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23' }).formatToParts(date)
  const value = (type: string) => parts.find((part) => part.type === type)!.value
  return `${value('year').padStart(4, '0')}-${value('month')}-${value('day')}T${value('hour')}:${value('minute')}:${value('second')}`
}

export function localInWorkspace(value: string | null | undefined, timeZone: string) {
  return value ? partsAt(new Date(value), timeZone) : ''
}

export function utcFromWorkspace(value: string, timeZone: string): string | null {
  if (!value) return null
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/.test(value)) throw new Error('请输入完整的工作空间本地日期和时间')
  const normalized = value.length === 16 ? `${value}:00` : value
  const local = Date.parse(`${normalized}Z`)
  if (!Number.isFinite(local) || new Date(local).toISOString().slice(0, 19) !== normalized) throw new Error('日期或时间无效')
  const offsets = new Set<number>()
  for (const day of [-2, -1, 0, 1, 2]) {
    const instant = local + day * 86_400_000
    offsets.add(Date.parse(`${partsAt(new Date(instant), timeZone)}Z`) - instant)
  }
  const candidates = [...offsets].map((offset) => local - offset)
    .filter((instant) => partsAt(new Date(instant), timeZone) === normalized)
  if (candidates.length !== 1) throw new Error('该时间在工作空间时区不存在或有夏令时歧义，请选择明确的时刻')
  return new Date(candidates[0]!).toISOString()
}
