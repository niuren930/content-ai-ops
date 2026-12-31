import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import OperationsPanel from './OperationsPanel.vue'

/** 使用接近配额并且存在积压的虚构空间。 */
const snapshot = {
  observedAt: '2026-09-12T12:00:00Z', quotaBytes: 100, usedBytes: 80,
  activity: { uploading: 0, uploadFailed: 1, quarantined: 2, uploadRetries: 1, auditSuccess: 42, auditDenied: 3 },
  queues: [{ kind: 'SCAN', failed: 0, pending: 2, processing: 0, completed: 1, expired: 0, retries: 3, retrying: 1, oldestReadySeconds: 60 }],
  tasks: [{ kind: 'SCAN', id: 'scan-only-a', status: 'PENDING', attempts: 2, traceId: 'trace-a', createdAt: '2026-09-12T11:00:00Z' }],
  truncated: true,
}

describe('任务监控', () => {
  it('只有扫描终态失败时展示处理步骤，明确区分失败与风险', async () => {
    const metrics = { ...snapshot, queues: snapshot.queues.map(queue => ({ ...queue, failed: 1 })) }
    const workspaceMetrics = vi.fn().mockResolvedValueOnce(metrics).mockResolvedValueOnce(snapshot)
    const wrapper = mount(OperationsPanel, { props: { workspaceId: 'a', api: { workspaceMetrics } as unknown as PlatformApi } })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.get('details').text()).toContain('发现风险的文件需单独处置')
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.find('details').exists()).toBe(false)
    wrapper.unmount()
  })

  it('按需读取、显示容量和积压告警、精确查询，撤权后清除快照', async () => {
    const workspaceMetrics = vi.fn().mockResolvedValueOnce(snapshot).mockResolvedValueOnce({ ...snapshot, tasks: [] })
      .mockRejectedValue(new Error('已撤权'))
    const wrapper = mount(OperationsPanel, { props: { workspaceId: 'a', api: { workspaceMetrics } as unknown as PlatformApi } })
    expect(workspaceMetrics).not.toHaveBeenCalled()
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('配额使用达到八成')
    expect(wrapper.text()).toContain('请核对任务链路')
    expect(wrapper.text()).toContain('仅显示最近 20 条')
    expect(wrapper.text()).toContain('scan-only-a')
    await wrapper.get('input').setValue(' trace-b ')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(workspaceMetrics).toHaveBeenLastCalledWith('a', 'trace-b')
    expect(wrapper.text()).toContain('没有匹配的后台任务')
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已撤权')
    expect(wrapper.text()).not.toContain('配额已用')
    wrapper.unmount()
  })

  it('切换工作空间后丢弃在途任务和链路信息', async () => {
    let finish!: (value: typeof snapshot) => void
    const workspaceMetrics = vi.fn(() => new Promise<typeof snapshot>(resolve => { finish = resolve }))
    const wrapper = mount(OperationsPanel, { props: { workspaceId: 'a', api: { workspaceMetrics } as unknown as PlatformApi } })
    await wrapper.get('button').trigger('click')
    await wrapper.setProps({ workspaceId: 'b' })
    finish(snapshot)
    await flushPromises()
    expect(wrapper.text()).not.toContain('trace-a')
    expect(wrapper.text()).toContain('查看监控')
    wrapper.unmount()
  })
})
