import { test, expect } from '@playwright/test'
import { Sessions, act, createWorkspace, fill, login, navigate } from './support'

/** 多会话真实冲突、离线恢复、空间切换和键盘出口不使用响应伪造。 */
test('浏览器验证键盘导航、离线输入保留、策略冲突恢复和退出后旧会话隔离', async ({ page, browser, request }, info) => {
  const sessions = new Sessions(browser, info, page)
  try {
    await sessions.prepare(request)
    const first = await createWorkspace(page, '交互状态空间 A')
    await page.reload()
    await expect(page.getByRole('main')).toHaveAttribute('aria-busy', 'false')
    await page.keyboard.press('Tab')
    await expect(page.getByRole('link', { name: '跳到主要内容' })).toBeFocused()
    await page.keyboard.press('Enter')
    await expect(page.getByRole('main')).toBeFocused()
    await navigate(page, '成员与权限')
    await expect(page.getByRole('main')).toBeFocused()
    const original = page.locator('form').filter({ has: page.getByRole('heading', { name: '文件保留策略', exact: true }) })
    await expect(original.getByLabel('最少保留天数')).toHaveValue('30')

    // 第二管理员会话先读取版本，再由第一会话更新，制造真实乐观锁冲突。
    const context = await browser.newContext({ baseURL: info.project.use.baseURL, viewport: info.project.use.viewport })
    try {
      const concurrent = await context.newPage()
      sessions.observe(concurrent)
      await login(concurrent, sessions.accounts.admin)
      await navigate(concurrent, '成员与权限')
      const stale = concurrent.locator('form').filter({ has: concurrent.getByRole('heading', { name: '文件保留策略', exact: true }) })
      await expect(stale.getByLabel('最少保留天数')).toHaveValue('30')
      await original.getByLabel('最少保留天数').fill('60')
      await act(page, 'PUT', /\/file-retention-policy$/, () => original.getByRole('button', { name: '保存保留策略' }).click())
      await stale.getByLabel('最少保留天数').fill('90')
      await act(concurrent, 'PUT', /\/file-retention-policy$/, () => stale.getByRole('button', { name: '保存保留策略' }).click(), 409)
      await expect(stale.getByRole('alert')).toContainText('核对冲突原因')
      await expect(stale.getByLabel('最少保留天数')).toHaveValue('90')
      await stale.getByRole('button', { name: '刷新保留策略' }).click()
      await expect(stale.getByLabel('最少保留天数')).toHaveValue('60')
      await stale.getByLabel('最少保留天数').fill('90')
      await act(concurrent, 'PUT', /\/file-retention-policy$/, () => stale.getByRole('button', { name: '保存保留策略' }).click())
    } finally {
      await context.close()
    }

    await test.step('管理员邀请并重发，已有账号通过概览确认加入', async () => {
      await page.getByLabel('受邀用户名').fill(sessions.accounts.consumer.username)
      await page.getByLabel('邀请受众组').fill('consultants')
      await act(page, 'POST', `/api/v1/workspaces/${first.id}/invitations`, () => page.getByRole('button', { name: '发送邀请' }).click(), 201)
      await act(page, 'POST', /\/invitations\/[^/]+\/reissue$/, () => page.getByRole('button', { name: '重发邀请' }).click())
      const recipient = await sessions.page('consumer')
      await expect(recipient.locator('.invitations')).toContainText('consultants')
      await act(recipient, 'POST', /\/invitations\/[^/]+\/accept$/, () => recipient.getByRole('button', { name: '接受邀请' }).click())
      await expect(recipient.locator('.topbar h2')).toHaveText(first.name)
      await expect(recipient.getByRole('button', { name: '接受邀请' })).toHaveCount(0)
      await expect(recipient.getByRole('navigation')).not.toContainText('成员与权限')
    })

    const second = await createWorkspace(page, '交互状态空间 B')
    await page.getByLabel('工作空间名称').fill('只属于空间 B 的未提交输入')
    await page.getByRole('combobox', { name: '当前工作空间', exact: true }).selectOption(first.id)
    await expect(page.locator('.topbar h2')).toHaveText('交互状态空间 A')
    await expect(page.getByLabel('工作空间名称')).toHaveValue('')
    await fill(page, { '工作空间名称': '离线保留的未提交输入' })
    const before = sessions.requests.filter(item => item.method !== 'GET').length
    await page.context().setOffline(true)
    await expect(page.getByRole('status')).toContainText('离线状态')
    await expect(page.getByLabel('工作空间名称')).toHaveValue('离线保留的未提交输入')
    await page.context().setOffline(false)
    await expect(page.getByRole('status')).toContainText('已恢复')
    await expect(page.getByLabel('工作空间名称')).toHaveValue('离线保留的未提交输入')
    expect(sessions.requests.filter(item => item.method !== 'GET')).toHaveLength(before)
    await page.getByRole('button', { name: '关闭网络提示' }).click()
    await page.context().setOffline(true)
    await page.getByRole('button', { name: '退出登录', exact: true }).click()
    await expect(page.getByLabel('用户名', { exact: true })).toBeVisible()
    await page.context().setOffline(false)
    await page.reload()
    await expect(page.getByRole('main')).toHaveCount(0)
    await expect(page.getByLabel('用户名', { exact: true })).toBeVisible()
    await login(page, sessions.accounts.admin)
    await expect(page.getByRole('combobox', { name: '当前工作空间', exact: true }).locator('option')).toHaveCount(3)
    await page.getByRole('combobox', { name: '当前工作空间', exact: true }).selectOption(second.id)
    await expect(page.locator('.topbar h2')).toHaveText('交互状态空间 B')
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  } finally {
    await sessions.finish()
  }
})
