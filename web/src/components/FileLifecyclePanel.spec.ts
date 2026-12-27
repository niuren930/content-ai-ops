import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { FileLifecycleView, WorkspacePermission } from '../types/api'
import FileLifecyclePanel from './FileLifecyclePanel.vue'
const file: FileLifecycleView = {
  fileId: 'file-1', originalName: 'lesson.txt', sizeBytes: 5, sha256: 'a'.repeat(64), mimeType: 'text/plain',
  lifecycleStatus: 'ACTIVE', securityStatus: 'CLEAN', lockVersion: 3,
  createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z', archivedAt: null,
  retainedUntil: '2026-02-01T00:00:00Z', archiveBlockers: [], deletionBlockers: ['AUDIT'], canManage: true, canPurge: false,
}
/** 提供默认受审计保护的文件，避免测试把正常业务文件当作可物理清理对象。 */
function client(overrides: Record<string, unknown> = {}) {
  return { listFiles: vi.fn(async () => ({ items: [file], page: 0, size: 20, hasMore: false })),
    fileLifecycle: vi.fn(async () => file), archiveFile: vi.fn(), restoreFile: vi.fn(), purgeFile: vi.fn(), ...overrides } as unknown as PlatformApi
}
/** 挂载资源中心文件保留子界面，权限显式传入。 */
function panel(api: PlatformApi, permissions: WorkspacePermission[] = ['FILE_READ', 'FILE_WRITE']) {
  return mount(FileLifecyclePanel, { props: { api, workspaceId: 'workspace-1', permissions } })
}
/** 点击检查后使用服务端重新读取的并发版本。 */
async function inspect(wrapper: ReturnType<typeof panel>) {
  await flushPromises()
  await wrapper.findAll('button').find(button => button.text() === '检查文件')!.trigger('click')
  await flushPromises()
}
describe('FileLifecyclePanel', () => {
  it('archives with the rechecked version and reason while keeping the historical file visible', async () => {
    const latest = { ...file, lockVersion: 7 }
    const api = client({ fileLifecycle: vi.fn(async () => latest), archiveFile: vi.fn(async () => ({ ...latest, lifecycleStatus: 'ARCHIVED', lockVersion: 8 })) })
    const wrapper = panel(api)
    await inspect(wrapper)
    await wrapper.get('input[aria-label="文件操作原因"]').setValue('停止使用')
    await wrapper.findAll('button').find(button => button.text() === '业务归档')!.trigger('click')
    await flushPromises()
    expect(api.archiveFile).toHaveBeenCalledWith('workspace-1', 'file-1', 7, '停止使用')
    expect(wrapper.text()).toContain('已归档')
    expect(wrapper.text()).toContain('字节和历史引用保留')
    expect(wrapper.emitted('changed')).toHaveLength(1)
    wrapper.unmount()
  })
  it('shows frozen reference blockers and prevents archive or purge writes', async () => {
    const protectedFile = { ...file, archiveBlockers: ['ASSET_VERSION'], deletionBlockers: ['ASSET_VERSION', 'AUDIT'] }
    const api = client({ fileLifecycle: vi.fn(async () => protectedFile) })
    const wrapper = panel(api, ['FILE_READ', 'FILE_WRITE', 'WORKSPACE_MANAGE_MEMBERS'])
    await inspect(wrapper)
    await wrapper.get('input[aria-label="文件操作原因"]').setValue('清理')
    const archive = wrapper.findAll('button').find(button => button.text() === '业务归档')!
    expect(archive.attributes('disabled')).toBeDefined()
    await archive.trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '检查物理删除')!.trigger('click')
    const purge = wrapper.findAll('button').find(button => button.text() === '确认物理删除')!
    expect(purge.attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('不可变资产版本引用')
    expect(wrapper.text()).toContain('审计引用')
    expect(api.archiveFile).not.toHaveBeenCalled()
    expect(api.purgeFile).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('requires the exact second confirmation before purging a qualifying orphan', async () => {
    const orphan = { ...file, deletionBlockers: [], canPurge: true }
    const api = client({ fileLifecycle: vi.fn(async () => orphan), purgeFile: vi.fn(async () => ({ ...orphan, lifecycleStatus: 'DELETED', canPurge: false, lockVersion: 4 })) })
    const wrapper = panel(api, ['FILE_READ', 'FILE_WRITE', 'WORKSPACE_MANAGE_MEMBERS'])
    await inspect(wrapper)
    await wrapper.get('input[aria-label="文件操作原因"]').setValue('保留期届满，核对无引用')
    await wrapper.findAll('button').find(button => button.text() === '检查物理删除')!.trigger('click')
    const purge = wrapper.findAll('button').find(button => button.text() === '确认物理删除')!
    await wrapper.get('input[aria-label="物理删除二次确认"]').setValue('DELETE wrong')
    expect(purge.attributes('disabled')).toBeDefined()
    await purge.trigger('click')
    expect(api.purgeFile).not.toHaveBeenCalled()
    await wrapper.get('input[aria-label="物理删除二次确认"]').setValue('DELETE file-1')
    await purge.trigger('click')
    await flushPromises()
    expect(api.purgeFile).toHaveBeenCalledWith('workspace-1', 'file-1', { lockVersion: 3, sha256: file.sha256, confirmation: 'DELETE file-1', reason: '保留期届满，核对无引用' })
    expect(wrapper.text()).toContain('已物理清理')
    expect(wrapper.findAll('button').some(button => button.text() === '恢复文件')).toBe(false)
    wrapper.unmount()
  })
  it('keeps archived state when integrity verification rejects restoration', async () => {
    const archived = { ...file, lifecycleStatus: 'ARCHIVED' as const }
    const api = client({ fileLifecycle: vi.fn(async () => archived), restoreFile: vi.fn(async () => { throw new Error('存储摘要不匹配') }) })
    const wrapper = panel(api)
    await inspect(wrapper)
    await wrapper.get('input[aria-label="文件操作原因"]').setValue('尝试恢复')
    await wrapper.findAll('button').find(button => button.text() === '恢复文件')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已归档')
    expect(wrapper.text()).toContain('存储摘要不匹配')
    expect(wrapper.emitted('changed')).toBeUndefined()
    wrapper.unmount()
  })
  it('does not grant write controls to a broad reader', async () => {
    const api = client({ fileLifecycle: vi.fn(async () => ({ ...file, canManage: false })) })
    const wrapper = panel(api, ['FILE_READ'])
    await inspect(wrapper)
    expect(wrapper.find('input[aria-label="文件操作原因"]').exists()).toBe(false)
    expect(wrapper.findAll('button').some(button => ['业务归档', '恢复文件', '检查物理删除'].includes(button.text()))).toBe(false)
    wrapper.unmount()
  })
  it('ignores a late detail response after another file was selected', async () => {
    let finish: (value: FileLifecycleView) => void = () => {}
    const second = { ...file, fileId: 'file-2', originalName: 'second.txt' }
    const api = client({ listFiles: vi.fn(async () => ({ items: [file, second], page: 0, size: 20, hasMore: false })),
      fileLifecycle: vi.fn().mockImplementationOnce(() => new Promise<FileLifecycleView>(resolve => { finish = resolve })).mockResolvedValueOnce(second) })
    const wrapper = panel(api)
    await flushPromises()
    const buttons = wrapper.findAll('button').filter(button => button.text() === '检查文件')
    await buttons[0]!.trigger('click')
    await buttons[1]!.trigger('click')
    await flushPromises()
    finish(file)
    await flushPromises()
    expect(wrapper.get('h3').text()).toContain('second.txt')
    wrapper.unmount()
  })
  it('hides cached write eligibility when current page permissions are read only', async () => {
    const api = client()
    const wrapper = panel(api, ['FILE_READ'])
    await inspect(wrapper)
    expect(wrapper.find('input[aria-label="文件操作原因"]').exists()).toBe(false)
    expect(wrapper.findAll('button').some(button => ['业务归档', '恢复文件', '检查物理删除'].includes(button.text()))).toBe(false)
    expect(api.archiveFile).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('invalidates an outstanding detail request when refreshing the file list', async () => {
    let finish: (value: FileLifecycleView) => void = () => {}
    const api = client({ fileLifecycle: vi.fn(() => new Promise<FileLifecycleView>(resolve => { finish = resolve })) })
    const wrapper = panel(api)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '检查文件')!.trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '刷新文件状态')!.trigger('click')
    await flushPromises()
    finish(file)
    await flushPromises()
    expect(wrapper.find('h3').exists()).toBe(false)
    expect(wrapper.find('input[aria-label="文件操作原因"]').exists()).toBe(false)
    wrapper.unmount()
  })
  it('discards the old page detail request when paging forward', async () => {
    let finish: (value: FileLifecycleView) => void = () => {}
    const second = { ...file, fileId: 'file-2', originalName: 'page-two.txt' }
    const api = client({ listFiles: vi.fn().mockResolvedValueOnce({ items: [file], page: 0, size: 20, hasMore: true })
      .mockResolvedValueOnce({ items: [second], page: 1, size: 20, hasMore: false }),
      fileLifecycle: vi.fn(() => new Promise<FileLifecycleView>(resolve => { finish = resolve })) })
    const wrapper = panel(api)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '检查文件')!.trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '下一页')!.trigger('click')
    await flushPromises()
    finish(file)
    await flushPromises()
    expect(wrapper.text()).toContain('第 2 页')
    expect(wrapper.get('table').text()).toContain('page-two.txt')
    expect(wrapper.find('h3').exists()).toBe(false)
    wrapper.unmount()
  })
  it('removes an archived row from the active filter while preserving the operation result', async () => {
    const api = client({ archiveFile: vi.fn(async () => ({ ...file, lifecycleStatus: 'ARCHIVED', lockVersion: 4 })) })
    const wrapper = panel(api)
    await flushPromises()
    await wrapper.get('select').setValue('ACTIVE')
    await flushPromises()
    await inspect(wrapper)
    await wrapper.get('input[aria-label="文件操作原因"]').setValue('按状态归档')
    await wrapper.findAll('button').find(button => button.text() === '业务归档')!.trigger('click')
    await flushPromises()
    expect(wrapper.get('table').text()).not.toContain('lesson.txt')
    expect(wrapper.get('h3').text()).toContain('已归档')
    expect(wrapper.emitted('changed')).toHaveLength(1)
    wrapper.unmount()
  })
  it('clears an existing confirmation when write permission is revoked', async () => {
    const wrapper = panel(client(), ['FILE_READ', 'FILE_WRITE', 'WORKSPACE_MANAGE_MEMBERS'])
    await inspect(wrapper)
    await wrapper.get('input[aria-label="文件操作原因"]').setValue('旧页面输入')
    await wrapper.findAll('button').find(button => button.text() === '检查物理删除')!.trigger('click')
    await wrapper.setProps({ permissions: ['FILE_READ'] })
    expect(wrapper.find('h3').exists()).toBe(false)
    expect(wrapper.find('input[aria-label="物理删除二次确认"]').exists()).toBe(false)
    wrapper.unmount()
  })

})
