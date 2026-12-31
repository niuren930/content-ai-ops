import { describe, expect, it } from 'vitest'
import { localInWorkspace, utcFromWorkspace, workspaceTime } from './time'

describe('workspace time', () => {
  it('同一时刻按空间跨日，两个夏令时切换点均按实际偏移显示', () => {
    expect(workspaceTime('2026-12-30T16:30:00Z', 'Asia/Shanghai', true)).toBe('2026-12-31')
    expect(workspaceTime('2026-12-30T16:30:00Z', 'UTC', true)).toBe('2026-12-30')
    expect(workspaceTime('2026-03-08T06:59:59Z', 'America/New_York')).toBe('2026-03-08 01:59:59')
    expect(workspaceTime('2026-03-08T07:00:00Z', 'America/New_York')).toBe('2026-03-08 03:00:00')
    expect(workspaceTime('2026-11-01T06:00:00Z', 'America/New_York')).toBe('2026-11-01 01:00:00')
    expect(workspaceTime(null, 'UTC')).toBe('未知')
  })

  it('uses the workspace timezone independently of the browser timezone', () => {
    expect(utcFromWorkspace('2026-01-01T08:30', 'Asia/Shanghai')).toBe('2026-01-01T00:30:00.000Z')
    expect(localInWorkspace('2026-01-01T00:30:00Z', 'Asia/Shanghai')).toBe('2026-01-01T08:30:00')
  })
  it('supports fractional-hour offsets and seconds', () => {
    expect(utcFromWorkspace('2026-01-01T05:30:15', 'Asia/Kolkata')).toBe('2026-01-01T00:00:15.000Z')
  })
  it('rejects nonexistent spring-forward and ambiguous fall-back times', () => {
    expect(() => utcFromWorkspace('2024-03-10T02:30', 'America/New_York')).toThrow('歧义')
    expect(() => utcFromWorkspace('2024-11-03T01:30', 'America/New_York')).toThrow('歧义')
  })
  it('keeps unknown dates empty and rejects invalid calendar dates', () => {
    expect(utcFromWorkspace('', 'UTC')).toBeNull()
    expect(localInWorkspace(null, 'UTC')).toBe('')
    expect(() => utcFromWorkspace('2026-02-30T10:00', 'UTC')).toThrow('无效')
  })
})
