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
