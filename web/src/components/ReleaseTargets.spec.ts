import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { ReleaseView } from '../types/api'
import ReleaseTargets from './ReleaseTargets.vue'

/** 仅保留进度展示需要的清单标识和时区。 */
const release = { id: 'r', workspaceId: 'ws', revision: { timezone: 'UTC' } } as ReleaseView
/** 两个成员一个领齐，另一个缺一项。 */
const progress = { capturedAt: '2026-01-01T00:00:00Z', expected: 2, complete: 1, confirmed: 1,
  missing: { page: 0, size: 10, hasMore: false, items: [{ userId: 'west', displayName: '西街店', missing: 1 }] } }

describe('按开放名单核对进度', () => {
  it('可核对未领人，权限收窄后刷新立即清空名单，读取失败不复用旧数据', async () => {
    const targetProgress = vi.fn().mockResolvedValueOnce(progress).mockResolvedValueOnce({ ...progress, missing: null })
      .mockRejectedValue(new Error('当前已无权限'))
    const wrapper = mount(ReleaseTargets, { props: { api: { targetProgress } as unknown as PlatformApi, release } })
    await flushPromises()
    expect(targetProgress).toHaveBeenCalledExactlyOnceWith('ws', 'r', 0, 10)
    expect(wrapper.get('.person').text()).toContain('西街店')
    expect(wrapper.get('progress').attributes('value')).toBe('1')
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('未领齐 1 人')
    expect(wrapper.text()).not.toContain('西街店')
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('当前已无权限')
    expect(wrapper.find('progress').exists()).toBe(false)
    wrapper.unmount()
  })

  it('单位进度区分一人和全员，单列未分配成员，撤权后不保留旧明细', async () => {
    const counts = { capturedAt: progress.capturedAt, expected: 2, complete: 1, confirmed: 1, allComplete: 0, allConfirmed: 0, unassigned: 1 }
    const unitProgress = vi.fn().mockResolvedValueOnce({ counts, units: { items: [{ unitId: 'east', name: '东街店', expected: 2, complete: 1, confirmed: 1 }], hasMore: true } })
      .mockResolvedValueOnce({ counts }).mockResolvedValueOnce({ counts: null })
    const targetProgress = vi.fn().mockResolvedValue(progress)
    const wrapper = mount(ReleaseTargets, { props: { api: { targetProgress, unitProgress } as unknown as PlatformApi, release } })
    await flushPromises()
    expect(unitProgress).not.toHaveBeenCalled()
    await wrapper.get('.switch button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('至少一人领齐 1 / 2 个单位')
    expect(wrapper.text()).toContain('全员确认 0 个单位')
    expect(wrapper.text()).toContain('1 名应领成员未分配单位')
    expect(wrapper.get('.person').text()).toContain('东街店')
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(unitProgress).toHaveBeenLastCalledWith('ws', 'r', 1, 10)
    expect(wrapper.text()).not.toContain('东街店')
    expect(wrapper.text()).toContain('单位明细仅对同时拥有成员管理权限')
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(unitProgress).toHaveBeenLastCalledWith('ws', 'r', 0, 10)
    expect(wrapper.text()).toContain('无法推算历史单位进度')
    expect(wrapper.find('progress').exists()).toBe(false)
    wrapper.unmount()
  })

  it('无历史快照和捕获时无人可领分别提示，均不能误报全部完成', async () => {
    const targetProgress = vi.fn().mockResolvedValueOnce({ capturedAt: null })
      .mockResolvedValueOnce({ ...progress, expected: 0, complete: 0, confirmed: 0 })
    const wrapper = mount(ReleaseTargets, { props: { api: { targetProgress } as unknown as PlatformApi, release } })
    await flushPromises()
    expect(wrapper.text()).toContain('无法推算应领人数')
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('开放时没有可领取的目标成员')
    expect(wrapper.find('progress').exists()).toBe(false)
    wrapper.unmount()
  })
})
