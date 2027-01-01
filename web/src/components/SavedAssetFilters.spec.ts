import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import SavedAssetFilters from './SavedAssetFilters.vue'

/** 同一浏览器下的两个身份共用存储，应用时只发送输入条件。 */
const props = { workspaceId: 'first', userId: 'reader', canReadFiles: true, extensions: ['txt', 'pdf'], query: '   手册 ',
  label: '门店', filter: '已有正式版本', extension: 'txt', sort: 'TITLE' as const }
/** 仅用于验证持久化字段和损坏数据的恢复。 */
const key = 'asset-filters.v1.first.reader'

afterEach(() => {
  vi.restoreAllMocks()
  localStorage.clear()
})

describe('内容库常用筛选', () => {
  it('按账号、空间和文件权限隔离，恢复时重新请求，重名不可覆盖', async () => {
    const view = mount(SavedAssetFilters, { props })
    await view.get('button').trigger('click')
    await view.get('input').setValue(' 第一组 ')
    await view.get('form').trigger('submit')
    expect(JSON.parse(localStorage.getItem(key)!)).toEqual([{ name: '第一组', status: 'PUBLISHED', keyword: '手册', label: '门店', extension: 'txt', sort: 'TITLE' }])
    await view.setProps({ query: '', label: '', extension: '', filter: '', sort: 'OLDEST' })
    await view.get('input').setValue('第一组')
    await view.get('form').trigger('submit')
    expect(view.text()).toContain('名称已使用')
    for (const context of [{ workspaceId: 'other' }, { workspaceId: 'first', userId: 'another' }]) {
      await view.setProps(context)
      expect(view.find('section').exists()).toBe(false)
      await view.get('button').trigger('click')
      expect(view.text()).not.toContain('第一组')
    }
    await view.setProps({ userId: 'reader', canReadFiles: false })
    await view.get('button').trigger('click')
    expect(view.find('.choices').exists()).toBe(false)
    await view.setProps({ canReadFiles: true })
    await view.get('.choices button').trigger('click')
    expect(view.emitted('update:query')).toEqual([['手册']])
    expect(view.emitted('update:filter')).toEqual([['已有正式版本']])
    expect(view.emitted('update:extension')).toEqual([['txt']])
    expect(view.emitted('update:sort')).toEqual([['TITLE']])
    expect(view.emitted('update:label')).toEqual([['门店']])
    expect(view.emitted('applied')).toHaveLength(1)
    await view.get('[aria-label="删除筛选 第一组"]').trigger('click')
    expect(JSON.parse(localStorage.getItem(key)!)).toEqual([])
    view.unmount()
  })
  it('损坏数据和浏览器拒绝写入时仍可搜索，不显示虚假的成功回执', async () => {
    localStorage.setItem(key, '{')
    const view = mount(SavedAssetFilters, { props })
    await view.get('button').trigger('click')
    expect(view.text()).toContain('无法读取本机筛选')
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('存储被禁用') })
    await view.get('input').setValue('手册')
    await view.get('form').trigger('submit')
    expect(view.text()).toContain('无法保存本机筛选')
    expect(view.find('.choices').exists()).toBe(false)
    expect(view.emitted('applied')).toBeUndefined()
    view.unmount()
  })
  it('丢弃不受支持的状态、排序和后缀，保留合法组合', async () => {
    const row = { name: '全站', status: '', keyword: '', label: '', extension: '', sort: 'NEWEST' }
    localStorage.setItem(key, JSON.stringify([null, { ...row, status: '__proto__' }, { ...row, sort: 'NONE' }, { ...row, extension: 'csv' }, row]))
    const view = mount(SavedAssetFilters, { props })
    await view.get('button').trigger('click')
    expect(view.findAll('.choices span')).toHaveLength(1)
    view.unmount()
  })
})
