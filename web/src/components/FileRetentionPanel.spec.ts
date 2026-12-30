import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import FileRetentionPanel from './FileRetentionPanel.vue'
describe('FileRetentionPanel', () => {
  it('submits the loaded policy version and explicit manual deletion setting', async () => {
    const policy = { minimumRetentionDays: 30, physicalDeletionEnabled: false, lockVersion: 4 }
    const api = { fileRetentionPolicy: vi.fn(async () => policy), updateFileRetentionPolicy: vi.fn(async () => ({ ...policy, lockVersion: 5 })) } as unknown as PlatformApi
    const wrapper = mount(FileRetentionPanel, { props: { api, workspaceId: 'workspace-1' } })
    await flushPromises()
    await wrapper.get('input[type="number"]').setValue(60)
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await wrapper.get('form').trigger('submit')
    expect(api.updateFileRetentionPolicy).not.toHaveBeenCalled()
    await wrapper.get('.warning input').setValue(true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.updateFileRetentionPolicy).toHaveBeenCalledWith('workspace-1', { minimumRetentionDays: 60, physicalDeletionEnabled: true, lockVersion: 4 })
    expect(wrapper.text()).toContain('引用保护继续生效')
    wrapper.unmount()
  })
  it('preserves edits on conflict and reloads the latest policy only on explicit refresh', async () => {
    const api = { fileRetentionPolicy: vi.fn().mockResolvedValueOnce({ minimumRetentionDays: 30, physicalDeletionEnabled: false, lockVersion: 0 })
      .mockResolvedValueOnce({ minimumRetentionDays: 90, physicalDeletionEnabled: false, lockVersion: 1 }), updateFileRetentionPolicy: vi.fn(async () => { throw new Error('策略已变化') }) } as unknown as PlatformApi
    const wrapper = mount(FileRetentionPanel, { props: { api, workspaceId: 'workspace-1' } })
    await flushPromises()
    await wrapper.get('input[type="number"]').setValue(60)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect((wrapper.get('input[type="number"]').element as HTMLInputElement).value).toBe('60')
    expect(wrapper.text()).toContain('策略已变化')
    await wrapper.findAll('button').find(button => button.text() === '刷新保留策略')!.trigger('click')
    await flushPromises()
    expect((wrapper.get('input[type="number"]').element as HTMLInputElement).value).toBe('90')
    wrapper.unmount()
  })
})
