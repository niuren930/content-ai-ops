import { test, expect, type Page } from '@playwright/test'
import type { UploadJob, WorkspaceMetrics } from '../src/types/api'
import { Sessions, act, createWorkspace, navigate, roles, row } from './support'

/** 真实浏览器只在越权探针中读取已登录会话，绝不注入令牌或伪造接口响应。 */
async function denied(page: Page, path: string, status: number, hidden: string) {
  const response = await page.evaluate(async path => {
    const token = localStorage.getItem('content-ai-ops.token')
    const result = await fetch(path, { headers: { satoken: token ?? '' } })
    return { status: result.status, body: await result.text() }
  }, path)
  expect(response.status).toBe(status)
  const { instance, ...problem } = JSON.parse(response.body)
  // instance 按契约回显调用者已知路径；错误详情及其他字段不能泄漏目标业务数据。
  expect(instance).toBe(path)
  expect(problem.status).toBe(status)
  expect(problem).not.toHaveProperty('data')
  expect(JSON.stringify(problem)).not.toContain(hidden)
}

/** 两个空间分别经文件选择器上传同一内容，文件身份及重复候选必须保持隔离。 */
async function upload(page: Page, root: string, filename = 'boundary.txt') {
  await navigate(page, '上传记录')
  await page.getByLabel('选择待上传文件').setInputFiles({ name: filename, mimeType: 'text/plain', buffer: Buffer.from('两个空间相同的合成正文') })
  await act(page, 'POST', root + '/upload-batches', () => page.getByRole('button', { name: '开始上传并预检' }).click(), 201)
  const queue = page.locator('.table-panel').filter({ has: page.getByRole('heading', { name: '上传队列', exact: true }) })
  const job = row(queue, filename)
  await expect(job).toContainText('待确认')
  return job
}

/** 按 MVP 5.1 复查六种身份、同摘要对象、显式拒绝及成员停用的真实服务端边界。 */
test('浏览器验证双空间六角色隔离、同文去重边界、显式拒绝与停用', async ({ page, browser, request }, info) => {
  const first = new Sessions(browser, info, page)
  const context = await browser.newContext({ baseURL: info.project.use.baseURL, viewport: info.project.use.viewport })
  const second = new Sessions(browser, info, await context.newPage())
  try {
    await first.prepare(request)
    const workspaceA = await createWorkspace(page, '浏览器隔离空间 A')
    await first.addMembers(workspaceA)
    await second.prepare(request)
    const adminB = await second.page('admin')
    const workspaceB = await createWorkspace(adminB, '浏览器隔离空间 B')
    await second.addMembers(workspaceB)
    const rootA = `/api/v1/workspaces/${workspaceA.id}`
    const rootB = `/api/v1/workspaces/${workspaceB.id}`
    const operatorB = await second.page('operator')
    const jobB = await upload(operatorB, rootB)
    await jobB.getByLabel('新建资产标题', { exact: true }).fill('只属于空间 B 的私有标题')
    const importedB = await act<UploadJob>(operatorB, 'POST', /\/upload-jobs\/[^/]+\/confirm$/, () => jobB.getByRole('button', { name: '新建资产', exact: true }).click())
    const operatorA = await first.page('operator')
    const jobA = await upload(operatorA, rootA)
    await expect(jobA).not.toContainText('只属于空间 B 的私有标题')
    await expect(jobA).not.toContainText('重复候选：')
    const importedA = await act<UploadJob>(operatorA, 'POST', /\/upload-jobs\/[^/]+\/confirm$/, () => jobA.getByRole('button', { name: '新建资产', exact: true }).click())
    expect(importedA.sha256).toBe(importedB.sha256)
    expect(importedA.fileId).not.toBe(importedB.fileId)
    expect(importedA.resultAssetId).not.toBe(importedB.resultAssetId)
    const duplicate = await upload(operatorA, rootA, 'renamed-copy.txt')
    await expect(duplicate).toContainText('重复候选：boundary')
    const skipped = await act<UploadJob>(operatorA, 'POST', /\/upload-jobs\/[^/]+\/confirm$/, () => duplicate.getByRole('button', { name: '跳过', exact: true }).click())
    expect(skipped.fileId).toBe(importedA.fileId)
    expect(skipped.confirmAction).toBe('SKIP')
    expect(skipped.resultAssetId ?? null).toBeNull()
    expect(skipped.duplicateAssets.map(asset => asset.assetId)).toContain(importedA.resultAssetId)
    expect(skipped.duplicateAssets.map(asset => asset.assetId)).not.toContain(importedB.resultAssetId)
    await navigate(operatorA, '内容库')
    await expect(operatorA.getByRole('table').first().locator('tbody tr')).toHaveCount(1)
    await operatorA.getByRole('searchbox', { name: '搜索内容库' }).fill('boundary')
    await operatorA.getByLabel('文件类型', { exact: true }).selectOption('txt')
    await operatorA.getByRole('button', { name: '常用筛选', exact: true }).click()
    await operatorA.getByLabel('筛选名称').fill('仅当前账号的文本')
    await operatorA.getByRole('button', { name: '保存当前筛选' }).click()
    await operatorA.reload()
    await operatorA.getByRole('button', { name: '常用筛选 · 1', exact: true }).click()
    await operatorA.getByRole('button', { name: '仅当前账号的文本', exact: true }).click()
    await expect(operatorA.getByLabel('文件类型', { exact: true })).toHaveValue('txt')
    await expect(operatorA.getByRole('searchbox', { name: '搜索内容库' })).toHaveValue('boundary')
    await expect(operatorA.getByRole('table').first().locator('tbody tr')).toHaveCount(1)
    expect(await operatorA.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    await operatorA.getByRole('button', { name: '删除筛选 仅当前账号的文本' }).click()
    await operatorA.getByRole('button', { name: '搜正文', exact: true }).click()
    const search = operatorA.getByRole('region', { name: '附件正文检索' })
    await search.getByLabel('正文关键词').fill('相同的合成')
    // 首次提交可能恰逢后台提取。等待实际命中，逐次核对未完成期间只能是当前文件在排队。
    const requests: Promise<import('../src/types/api').FileTextSearch>[] = []
    const trackSearch = (response: import('@playwright/test').Response) => {
      if (new URL(response.url()).pathname === rootA + '/library/text-search') requests.push(response.json().then(body => body.data))
    }
    operatorA.on('response', trackSearch)
    await act(operatorA, 'POST', rootA + '/library/text-search', () => search.getByRole('button', { name: '搜索正文', exact: true }).click())
    await expect(search.locator('mark')).toHaveText('相同的合成', { timeout: 40000 })
    operatorA.off('response', trackSearch)
    const responses = await Promise.all(requests)
    for (const prior of responses.slice(0, -1)) {
      expect(prior.coverage.pending).toBe(1)
      expect(prior.hits.items).toEqual([])
    }
    expect(responses.at(-1)!.hits.items.map(hit => hit.file.fileId)).toEqual([importedA.fileId])
    await expect(search.locator('.snippet')).toHaveText('两个空间相同的合成正文')
    await search.getByRole('button', { name: '预览命中附件 boundary.txt' }).click()
    const preview = operatorA.getByRole('dialog', { name: '资产文件预览' })
    await expect(preview.locator('pre')).toHaveText('两个空间相同的合成正文')
    await operatorA.keyboard.press('Escape')
    await expect(preview).not.toBeVisible()
    await search.getByRole('button', { name: 'boundary', exact: true }).click()
    await expect(operatorA.getByRole('heading', { level: 1 })).toHaveText('boundary')
    await operatorA.getByRole('button', { name: '返回内容库' }).click()
    await expect(search.locator('mark')).toHaveText('相同的合成')
    await operatorA.getByRole('button', { name: '浏览内容库' }).click()
    await expect(operatorA.getByLabel('文件类型', { exact: true })).toHaveValue('txt')
    await expect(operatorA.getByRole('searchbox', { name: '搜索内容库' })).toHaveValue('boundary')

    for (const actor of Object.keys(roles) as (keyof typeof roles)[]) {
      const actorPage = await first.page(actor)
      await expect(actorPage.getByRole('combobox', { name: '当前工作空间', exact: true }).locator('option')).toHaveCount(2)
      await denied(actorPage, rootB + '/assets', 403, '只属于空间 B 的私有标题')
    }
    await denied(operatorA, rootA + `/assets/${importedB.resultAssetId}`, 404, '只属于空间 B 的私有标题')
    await denied(operatorA, rootA + `/files/${importedB.fileId}/lifecycle`, 404, importedB.fileId!)
    await denied(operatorA, rootB + '/exports/business', 403, workspaceB.id)
    await denied(operatorA, rootB + '/exports/business/details', 403, workspaceB.id)
    await navigate(operatorA, '内容库')
    await expect(operatorA.getByRole('table').first()).not.toContainText('只属于空间 B 的私有标题')

    // 角色仍为运营，通过管理表单显式拒绝导出，旧页面按钮必须重新经过服务端权限判断。
    await navigate(operatorA, '反馈与统计')
    await operatorA.getByRole('button', { name: '业务导出' }).click()
    await navigate(page, '成员与权限')
    await row(page, first.accounts.operator.displayName).getByRole('button', { name: '配置角色与状态', exact: true }).click()
    await page.locator('details.denials summary').click()
    await page.getByLabel('搜索权限').fill('导出')
    await page.locator('input[value="EXPORT_DATA"]').check()
    await act(page, 'PUT', /\/members\/[^/]+$/, () => page.getByRole('button', { name: '保存配置', exact: true }).click())
    await act(operatorA, 'GET', rootA + '/exports/business/details', () => operatorA.getByRole('button', { name: '下载业务明细 JSON' }).click(), 403)
    await act(operatorA, 'GET', rootA + '/exports/business', () => operatorA.getByRole('button', { name: '生成导出摘要' }).click(), 403)
    await expect(operatorA.getByRole('alert')).toBeVisible()
    await navigate(operatorA, '首页')
    await navigate(operatorA, '反馈与统计')
    await expect(operatorA.getByRole('button', { name: '业务导出' })).toHaveCount(0)
    await expect(operatorA.getByRole('button', { name: '生成导出摘要' })).toHaveCount(0)

    await row(page, first.accounts.operator.displayName).getByRole('button', { name: '配置角色与状态', exact: true }).click()
    await page.getByRole('combobox', { name: '成员状态', exact: true }).selectOption('DISABLED')
    await expect(page.getByRole('button', { name: '保存配置', exact: true })).toBeDisabled()
    await page.getByRole('checkbox', { name: /确认停用/ }).check()
    await act(page, 'PUT', /\/members\/[^/]+$/, () => page.getByRole('button', { name: '保存配置', exact: true }).click())
    await denied(operatorA, rootA + '/assets', 403, importedA.resultAssetId!)
    await navigate(page, '审计记录')
    await expect(page.getByRole('table')).toContainText('MEMBERSHIP_UPDATE')
    // 真实上传的链路可以查到同一空间的中继与扫描，内容角色没有观测权限。
    await denied(operatorB, rootB + '/operations/metrics', 403, workspaceB.id)
    await page.getByRole('button', { name: '任务与容量' }).click()
    const metricsPath = rootA + '/operations/metrics'
    const metrics = await act<WorkspaceMetrics>(page, 'GET', metricsPath, () => page.getByRole('button', { name: '查看监控' }).click())
    expect(metrics.usedBytes).toBe(importedA.sizeBytes)
    const trace = metrics.tasks.find(task => task.kind === 'SCAN')?.traceId
    expect(trace).toBeTruthy()
    await page.getByLabel('请求或链路 ID').fill(trace!)
    const selected = await act<WorkspaceMetrics>(page, 'GET', metricsPath, () => page.getByRole('button', { name: '查询任务' }).click())
    expect(selected.tasks.map(task => task.kind).sort()).toEqual(['OUTBOX', 'SCAN'])
    await expect(page.getByRole('region', { name: '后台任务明细' })).toContainText(trace!)
    await expect(page.getByRole('region', { name: '任务与容量监控' })).not.toContainText('只属于空间 B 的私有标题')
  } finally {
    try { await first.finish() } finally {
      try { await second.finish() } finally { await context.close() }
    }
  }
})
