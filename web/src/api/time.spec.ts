import { describe, expect, it } from 'vitest'
import { localInWorkspace, utcFromWorkspace } from './time'

describe('workspace time', () => {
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
