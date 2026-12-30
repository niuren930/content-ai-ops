import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import SettingsPanel from './SettingsPanel.vue'

/** 不规则字节配额验证切换单位时不会发生隐式取整。 */
const policy = { workspaceQuotaBytes: 1073741825, maxFileSizeBytes: 1048576, allowedExtensions: ['png'], lockVersion: 4 }
const workspace = { id: 'a', name: '演示空间', timezone: 'Asia/Shanghai', createdAt: '2026-01-01T00:00:00Z' }

describe('工作空间系统设置', () => {
  it('切换策略不丢草稿，扩展名规范化，容量按原始字节提交并保留并发版本', async () => {
    const api = {
      uploadPolicy: vi.fn().mockResolvedValue({ ...policy }),
      updateUploadPolicy: vi.fn().mockResolvedValue(policy),
      fileRetentionPolicy: vi.fn().mockResolvedValue({ minimumRetentionDays: 30, physicalDeletionEnabled: false, lockVersion: 0 }),
    }
    const wrapper = mount(SettingsPanel, { props: { api: api as unknown as PlatformApi, workspace } })
    await flushPromises()
    expect(api.fileRetentionPolicy).not.toHaveBeenCalled()
    await wrapper.get('input').setValue('.PNG，png, PDF')
    await wrapper.get('[aria-label="空间存储配额单位"]').setValue(String(1024 ** 3))
    await wrapper.get('input[type=number]').setValue('1.5')
    await wrapper.findAll('nav button')[1]!.trigger('click')
    await flushPromises()
    expect(api.fileRetentionPolicy).toHaveBeenCalledWith('a')
    await wrapper.get('nav button').trigger('click')
    expect(wrapper.get('input').element.value).toBe('.PNG，png, PDF')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.updateUploadPolicy).toHaveBeenCalledWith('a', { ...policy, allowedExtensions: ['png','pdf'], maxFileSizeBytes: 1572864 })
    expect(wrapper.get('input').element.value).toBe('png')
  })

  it('无效类型和非整数字节不能保存', async () => {
    const api = { uploadPolicy: vi.fn().mockResolvedValue({ ...policy }), updateUploadPolicy: vi.fn() }
    const wrapper = mount(SettingsPanel, { props: { api: api as unknown as PlatformApi, workspace } })
    await flushPromises()
    await wrapper.get('input').setValue('*.pdf')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.get('[role=alert]').text()).toContain('有效扩展名')
    await wrapper.get('input').setValue('pdf')
    await wrapper.get('input[type=number]').setValue('0.1')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.get('[role=alert]').text()).toContain('正整数字节')
    expect(api.updateUploadPolicy).not.toHaveBeenCalled()
  })
})
