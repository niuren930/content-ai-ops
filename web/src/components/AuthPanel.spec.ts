import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import AuthPanel from './AuthPanel.vue'

describe('AuthPanel', () => {
  it('emits normalized login credentials', async () => {
    const wrapper = mount(AuthPanel, {
      props: {
        mode: 'login',
        busy: false,
        errorMessage: '',
        notice: '',
      },
    })
    const inputs = wrapper.findAll('input')
    await inputs[0]?.setValue('alice')
    await inputs[1]?.setValue('password123')

    await wrapper.find('form').trigger('submit')

    expect(wrapper.emitted('authenticate')?.[0]?.[0]).toEqual({
      mode: 'login',
      username: 'alice',
      password: 'password123',
      displayName: '',
    })
  })

  it('switches to registration mode from the tab button', async () => {
    const wrapper = mount(AuthPanel, {
      props: {
        mode: 'login',
        busy: false,
        errorMessage: '',
        notice: '',
      },
    })

    await wrapper.findAll('button')[1]?.trigger('click')

    expect(wrapper.emitted('update:mode')?.[0]).toEqual(['register'])
  })
})

describe('认证恢复交互', () => {
  it('恢复期间播报加载、冻结表单与模式切换，阻止重复提交', async () => {
    const wrapper = mount(AuthPanel, { props: { mode: 'login', busy: true, restoring: true, errorMessage: '', notice: '' } })
    expect(wrapper.get('[role="status"]').text()).toContain('正在恢复登录会话')
    expect(wrapper.get('form').attributes('aria-busy')).toBe('true')
    expect(wrapper.findAll('input').every(input => input.attributes('disabled') !== undefined)).toBe(true)
    expect(wrapper.findAll('.auth-tabs button').every(button => button.attributes('disabled') !== undefined)).toBe(true)
    await wrapper.get('form').trigger('submit')
    expect(wrapper.emitted('authenticate')).toBeUndefined()
    wrapper.unmount()
  })

  it('失败恢复入口只重新查询会话，保留已填认证输入', async () => {
    const wrapper = mount(AuthPanel, { props: { mode: 'login', busy: false, recoverable: true, errorMessage: '网络暂时不可用', notice: '' } })
    await wrapper.get('input').setValue('reader')
    await wrapper.findAll('button').find(button => button.text() === '重试恢复会话')!.trigger('click')
    expect(wrapper.emitted('restoreSession')).toHaveLength(1)
    expect(wrapper.emitted('authenticate')).toBeUndefined()
    expect(wrapper.get('input').element.value).toBe('reader')
    wrapper.unmount()
  })
})
