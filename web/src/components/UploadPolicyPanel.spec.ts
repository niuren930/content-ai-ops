import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client'
import type { PlatformApi } from '../api/platform'
import UploadPolicyPanel from './UploadPolicyPanel.vue'

/** 当前服务端策略，冲突后的重读使用更高版本。 */
const policy = { allowedExtensions: ['txt'], maxFileSizeBytes: 1024, workspaceQuotaBytes: 10240, lockVersion: 3 }

describe('上传限制恢复入口', () => {
  it('首屏失败后允许显式重读，成功即清除错误且不调用保存', async () => {
    const api = {
      uploadPolicy: vi.fn().mockRejectedValueOnce(new TypeError('Failed to fetch')).mockResolvedValue(policy),
      updateUploadPolicy: vi.fn(),
    } as unknown as PlatformApi
    const wrapper = mount(UploadPolicyPanel, { props: { api, workspaceId: 'a' } })
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('无法连接服务')
    await wrapper.findAll('button').find(button => button.text() === '重新读取当前状态')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.get('input').element.value).toBe('txt')
    expect(api.updateUploadPolicy).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('冲突保留输入，刷新后使用最新版本，未经再次提交不保存', async () => {
    const api = {
      uploadPolicy: vi.fn().mockResolvedValueOnce(policy).mockResolvedValueOnce({ ...policy, lockVersion: 4, allowedExtensions: ['pdf'] }),
      updateUploadPolicy: vi.fn().mockRejectedValueOnce(new ApiError('上传策略已变化', 409, 'CONFLICT', 'request-1'))
        .mockResolvedValue({ ...policy, lockVersion: 5 }),
    } as unknown as PlatformApi
    const wrapper = mount(UploadPolicyPanel, { props: { api, workspaceId: 'a' } })
    await flushPromises()
    await wrapper.get('input').setValue('txt, pdf')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('input').element.value).toBe('txt, pdf')
    expect(wrapper.get('[role="alert"]').text()).toContain('核对冲突原因')
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    await wrapper.findAll('button').find(button => button.text() === '刷新上传限制')!.trigger('click')
    await flushPromises()
    expect(wrapper.get('input').element.value).toBe('pdf')
    expect(api.updateUploadPolicy).toHaveBeenCalledTimes(1)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.updateUploadPolicy).toHaveBeenLastCalledWith('a', { ...policy, allowedExtensions: ['pdf'], lockVersion: 4 })
    expect(wrapper.get('[role="status"]').text()).toContain('已更新')
    wrapper.unmount()
  })
})
