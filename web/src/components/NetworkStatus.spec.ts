import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import NetworkStatus from './NetworkStatus.vue'

afterEach(() => vi.restoreAllMocks())

describe('网络状态提示', () => {
  it('从离线到恢复只播报提示，不发送任何网络请求；卸载后移除监听', async () => {
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    const remove = vi.spyOn(window, 'removeEventListener')
    const wrapper = mount(NetworkStatus)
    expect(wrapper.get('[role="status"]').text()).toContain('离线状态')
    online.mockReturnValue(true)
    window.dispatchEvent(new Event('online'))
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('已恢复')
    expect(wrapper.text()).toContain('手动提交')
    expect(fetchSpy).not.toHaveBeenCalled()
    await wrapper.get('button').trigger('click')
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    wrapper.unmount()
    expect(remove).toHaveBeenCalledWith('online', expect.any(Function))
    expect(remove).toHaveBeenCalledWith('offline', expect.any(Function))
  })

  it('首次在线不产生提示，运行中断网也会保留明确的恢复说明', async () => {
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true)
    const wrapper = mount(NetworkStatus)
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    online.mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('请先重新读取状态')
    expect(wrapper.find('button').exists()).toBe(false)
    wrapper.unmount()
  })
})
