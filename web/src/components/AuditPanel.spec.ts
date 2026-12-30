import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { AuditEvent } from '../types/api'
import AuditPanel from './AuditPanel.vue'

/** 两条事件落在同一 UTC 日期的不同空间自然日。 */
const event: AuditEvent = {
  id: 'one', workspaceId: 'studio', actorUserId: 'account', subject: '运营甲', action: 'MEMBERSHIP_UPDATE',
  objectType: 'MEMBERSHIP', objectId: 'member-id', outcome: 'SUCCESS', requestId: 'req-a', traceId: 'trace-a',
  createdAt: '2026-04-04T15:59:59Z',
}
const props = {
  events: [event, { ...event, id: 'two', subject: '用户乙', action: 'WORKSPACE_ACTION', outcome: 'DENIED' as const,
    requestId: 'req-b', traceId: 'trace-b', createdAt: '2026-04-04T16:00:00Z' },
  { ...event, id: 'three', subject: '不应显示的成员', workspaceId: 'other' }],
  denied: false, timezone: 'Asia/Shanghai', workspaceId: 'studio', state: { more: true, loading: false, error: '', notice: '' },
}

describe('审计管理', () => {
  it('按自然日和请求标识筛选，区分空结果、无效日期和更早记录', async () => {
    const wrapper = mount(AuditPanel, { props })
    expect(wrapper.findAll('.event')).toHaveLength(2)
    expect(wrapper.text()).not.toContain('不应显示的成员')
    await wrapper.get('[aria-label="开始日期"]').setValue('2026-04-05')
    expect(wrapper.get('time').text()).toBe('2026-04-05 00:00:00')
    expect(wrapper.get('.event').text()).toContain('用户乙')
    await wrapper.get('[aria-label="搜索审计"]').setValue('req-a')
    expect(wrapper.text()).toContain('已加载的记录中没有匹配项')
    await wrapper.get('.more button').trigger('click')
    expect(wrapper.emitted('refresh')).toEqual([[true]])
    await wrapper.get('[aria-label="结束日期"]').setValue('2026-04-04')
    expect(wrapper.get('[role=alert]').text()).toContain('开始日期')
    await wrapper.get('.tools .quiet').trigger('click')
    await wrapper.get('[aria-label="搜索审计"]').setValue('更新成员')
    expect(wrapper.get('.event').text()).toContain('MEMBERSHIP_UPDATE')
    await wrapper.get('[aria-label="筛选结果"]').setValue('DENIED')
    expect(wrapper.find('.event').exists()).toBe(false)
  })

  it('只在主动追踪时加载监控，返回保留条件，权限撤销时清空', async () => {
    const workspaceMetrics = vi.fn().mockResolvedValue({ usedBytes: 1, quotaBytes: 20, queues: [], tasks: [], activity: {}, observedAt: event.createdAt })
    const wrapper = mount(AuditPanel, { props: { ...props, api: { workspaceMetrics } as unknown as PlatformApi } })
    await wrapper.get('.denied').trigger('click')
    await wrapper.get('.event button').trigger('click')
    expect(wrapper.get('.detail').text()).toContain('req-b')
    expect(workspaceMetrics).not.toHaveBeenCalled()
    await wrapper.get('.detail button').trigger('click')
    await flushPromises()
    expect(workspaceMetrics).toHaveBeenCalledWith('studio', 'trace-b')
    await wrapper.get('nav button').trigger('click')
    expect(wrapper.findAll('.event')).toHaveLength(1)
    expect(wrapper.get('.detail').text()).toContain('trace-b')
    await wrapper.setProps({ denied: true })
    expect(wrapper.text()).not.toContain('trace-b')
    expect(wrapper.find('table').exists()).toBe(false)
    expect(wrapper.find('nav').exists()).toBe(false)
  })
})
