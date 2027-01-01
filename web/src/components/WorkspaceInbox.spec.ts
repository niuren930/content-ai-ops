import { DOMWrapper, flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { InboxNotice } from '../types/api'
import WorkspaceInbox from './WorkspaceInbox.vue'

/** 已授权列表仅包含业务标题、标识和服务端截止阶段。 */
const task: InboxNotice = { key: 'one', kind: 'ORDER_REVIEW', targetId: 'order', title: '区域培训', read: false, urgency: 'SOON', dueAt: '2028-01-01T18:00:00Z' }
/** 单页加载的测试替身，模拟浏览器原生模态框开关。 */
async function setup() {
  const api = { unreadNotices: vi.fn().mockResolvedValue(1), inbox: vi.fn().mockResolvedValue({ items: [task], hasMore: false }), readNotices: vi.fn().mockResolvedValue(null) }
  const wrapper = mount(WorkspaceInbox, { props: { api: api as unknown as PlatformApi, workspaceId: 'a', name: '甲空间', timezone: 'Asia/Shanghai', busy: false }, attachTo: document.body })
  // 查询真实传送到页面的弹窗，模拟 jsdom 缺少的原生模态行为。
  Object.defineProperties(HTMLDialogElement.prototype, {
    showModal: { configurable: true, value(this: HTMLDialogElement) { this.open = true } },
    close: { configurable: true, value(this: HTMLDialogElement) {
      if (!this.open) return
      this.open = false
      this.dispatchEvent(new Event('close'))
    } },
  })
  await flushPromises()
  /** 只通过真正的页面入口打开。 */
  async function show() {
    await wrapper.get('.inbox-button').trigger('click')
    await flushPromises()
    expect(dialog.element.open).toBe(true)
  }
  const dialog = new DOMWrapper(document.body.querySelector<HTMLDialogElement>('dialog')!)
  return { api, wrapper, dialog, show }
}

afterEach(() => {
  Reflect.deleteProperty(HTMLDialogElement.prototype, 'showModal')
  Reflect.deleteProperty(HTMLDialogElement.prototype, 'close')
  vi.restoreAllMocks()
  vi.useRealTimers()
})

describe('空间消息中心', () => {
  it('未展开仅查询数量，关闭后释放标题，访问目标不隐式标为已读', async () => {
    const { api, wrapper, dialog, show } = await setup()
    expect(api.unreadNotices).toHaveBeenCalledExactlyOnceWith('a')
    expect(api.inbox).not.toHaveBeenCalled()
    expect(dialog.find('h2').exists()).toBe(false)
    await show()
    expect(dialog.text()).toContain('2028-01-02 02:00:00')
    expect(dialog.text()).toContain('48 小时内到期')
    await dialog.get('.visit').trigger('click')
    expect(wrapper.emitted('visit')).toEqual([[{ kind: 'ORDER_REVIEW', targetId: 'order', detailId: undefined }]])
    expect(api.readNotices).not.toHaveBeenCalled()
    expect(dialog.element.open).toBe(false)
    expect(dialog.text()).not.toContain('区域培训')
    wrapper.unmount()
  })
  it('按当前页仅提交未读键，失败不伪报成功，并可重新读取', async () => {
    const { api, wrapper, dialog, show } = await setup()
    api.inbox.mockResolvedValueOnce({ items: [task, { ...task, key: 'read', read: true }], hasMore: true })
    await show()
    api.readNotices.mockRejectedValueOnce(new Error('权限已更新'))
    await dialog.get('footer button').trigger('click')
    await flushPromises()
    expect(api.readNotices).toHaveBeenCalledExactlyOnceWith('a', ['one'])
    expect(dialog.get('[role=alert]').text()).toContain('权限已更新')
    expect(dialog.text()).not.toContain('区域培训')
    expect(wrapper.find('.badge').exists()).toBe(false)
    await dialog.get('.reload').trigger('click')
    await flushPromises()
    api.unreadNotices.mockResolvedValue(0)
    api.inbox.mockResolvedValue({ items: [{ ...task, read: true }], hasMore: false })
    await dialog.get('article .mark').trigger('click')
    await flushPromises()
    expect(dialog.get('h2').text()).toContain('0 条未读')
    expect(dialog.get('article .read').text()).toBe('已读')
    wrapper.unmount()
  })
  it('翻页后切换条件回到第一页，旧请求迟到不能覆盖当前列表', async () => {
    const { api, wrapper, dialog, show } = await setup()
    api.inbox.mockResolvedValueOnce({ items: [task], hasMore: true })
    await show()
    let finish!: (value: unknown) => void
    api.inbox.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    await dialog.get('[aria-label="下一页"]').trigger('click')
    expect(api.inbox).toHaveBeenLastCalledWith('a', 'ALL', 1, 10)
    await dialog.get('.controls button:nth-child(3)').trigger('click')
    await flushPromises()
    expect(api.inbox).toHaveBeenLastCalledWith('a', 'URGENT', 0, 10)
    finish({ items: [{ ...task, title: '旧标题' }], hasMore: true })
    await flushPromises()
    expect(dialog.text()).not.toContain('旧标题')
    wrapper.unmount()
  })
  it('后台页停止轮询并清空列表，返回前台后重查，撤权时不保留可见记录', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const hidden = vi.spyOn(document, 'hidden', 'get').mockReturnValue(false)
    const { api, wrapper, dialog, show } = await setup()
    await show()
    hidden.mockReturnValue(true)
    document.dispatchEvent(new Event('visibilitychange'))
    await vi.advanceTimersByTimeAsync(120000)
    expect(api.inbox).toHaveBeenCalledTimes(1)
    expect(dialog.text()).not.toContain('区域培训')
    hidden.mockReturnValue(false)
    document.dispatchEvent(new Event('visibilitychange'))
    await flushPromises()
    expect(dialog.text()).toContain('区域培训')
    api.inbox.mockRejectedValueOnce(new Error('不再属于该空间'))
    await vi.advanceTimersByTimeAsync(60000)
    await flushPromises()
    expect(dialog.text()).not.toContain('区域培训')
    expect(dialog.text()).toContain('不再属于该空间')
    wrapper.unmount()
    await vi.advanceTimersByTimeAsync(60000)
    expect(api.inbox).toHaveBeenCalledTimes(3)
  })
})
