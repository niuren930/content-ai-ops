import { test, expect, type Page } from '@playwright/test'
import type { AssetVersion, CoverageView, DeliverableVersion, FeedbackDetail, ImportJobDetail, Plan, ReleaseView, UploadBatch, UploadJob, WorkOrder, ClaimView } from '../src/types/api'
import { Sessions, act, createWorkspace, date, downloadBytes, fill, navigate, row } from './support'

/** 通过资产目录进入独立详情并检查分区，确保后续只操作指定资产。 */
async function openVersionPanel(page: Page, asset: string) {
  await navigate(page, '内容库')
  await page.getByRole('searchbox', { name: '搜索内容库' }).fill(asset)
  await row(page.locator('.page-section').first(), asset).getByRole('button', { name: /管理文件|当前资产/ }).click()
  await expect(page).toHaveURL(/\/workspaces\/[^/]+\/assets\/[^/]+$/)
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(asset)
  await page.getByRole('button', { name: '版本、许可与审核', exact: true }).click()
  return page.locator('.version-panel')
}

/** 版本许可声明只能通过可见表单输入，实际发布仍由独立发布身份完成。 */
async function registerVersion(page: Page, asset: string, title: string) {
  const panel = await openVersionPanel(page, asset)
  await panel.getByText('登记新稿或退回后的修订版本', { exact: true }).click()
  const form = panel.locator('.new-version form')
  await fill(form, { '版本标题': title, '资料类型': 'guide' })
  await form.getByRole('group', { name: '锁定本版本文件' }).getByRole('checkbox').first().check()
  await form.getByText('填写来源与许可声明', { exact: true }).click()
  await fill(form, { '来源类型': 'SELF_AUTHORED', '来源名称': '合成来源', '作者或机构': '虚构团队', '取得方式': '自制', '取得时间': date(-2), '出处': 'synthetic-only', '许可证据或内部权属依据': '虚构权属证据', '允许受众（逗号分隔）': 'consultants', '允许渠道（逗号分隔）': 'LOCAL', '允许地域（逗号分隔）': 'CN', '许可开始': date(-1), '许可结束（不含此刻）': date(90) })
  await form.getByRole('group', { name: '允许用途', exact: true }).getByLabel('内部使用', { exact: true }).uncheck()
  await form.getByRole('group', { name: '允许用途', exact: true }).getByLabel('对外发放', { exact: true }).check()
  return act<AssetVersion>(page, 'POST', /\/assets\/[^/]+\/versions$/, () => form.getByRole('button', { name: '确认登记为独立新版本' }).click(), 201)
}

/** 在资产列表定位版本，避免依赖后端 UUID、列表首项或测试专用 DOM 属性。 */
async function openVersion(page: Page, asset: string, version: string) {
  const panel = await openVersionPanel(page, asset)
  await panel.getByLabel('查看版本').selectOption(version)
  await expect(panel.locator('.version-detail')).toBeVisible()
  return panel
}

/** 从页面登记和启用计划，需求修订在其后通过另一组可见表单追加。 */
async function createPlan(page: Page, title: string, next = false) {
  await navigate(page, '内容计划')
  await page.getByRole('button', { name: '新建计划', exact: true }).click()
  const form = page.locator('.planning-form').filter({ has: page.getByRole('button', { name: '创建计划草稿', exact: true }) })
  await fill(form, { '计划标题': title, '目标受众': 'consultants', '渠道': 'LOCAL', '地域': 'CN', '计划时区': 'Asia/Shanghai', '使用开始': date(next ? 25 : 8), '使用结束': date(next ? 35 : 15), '准备截止': date(next ? 18 : 1) })
  await form.getByLabel('允许用途').selectOption('EXTERNAL')
  return act<Plan>(page, 'POST', /\/plans$/, () => form.getByRole('button', { name: '创建计划草稿' }).click(), 201)
}

/** 看板只展示可见任务，明确选择目标后再操作独立详情。 */
async function openWorkOrder(page: Page) {
  await navigate(page, '协作任务')
  await page.locator('.board-card').filter({ hasText: '浏览器案例补制' }).click()
  await expect(page).toHaveURL(/\/workspaces\/[^/]+\/work-orders\/[^/]+$/)
  await expect(page.locator('.work-order-summary h2')).toHaveText('浏览器案例补制')
}

/** 制作稿件通过真实上传、扫描与逐项证据提交；v1/v2 使用不同的字节和文件名。 */
async function submitDeliverable(page: Page, revision: number) {
  await openWorkOrder(page)
  const form = page.locator('.deliverable-submit')
  const filename = `case-v${revision}.txt`
  await form.getByLabel('选择制作稿件文件').setInputFiles({ name: filename, mimeType: 'text/plain', buffer: Buffer.from(`合成案例第${revision}版正文`) })
  await act(page, 'POST', /\/assets\/[^/]+\/files$/, () => form.getByRole('button', { name: '上传到本单' }).click(), 201)
  await expect.poll(async () => {
    await form.getByRole('button', { name: '刷新文件', exact: true }).click()
    return form.locator('.staging-file-list label').filter({ hasText: filename }).textContent()
  }).toContain('CLEAN')
  for (const checkbox of await form.locator('.staging-file-list input').all()) await checkbox.uncheck()
  await form.getByLabel(new RegExp(filename)).check()
  await fill(form, { '稿件标题': `案例稿 v${revision}`, '提交说明': '按独立审核意见提交', 'CONTENT_CORRECT 验收证据': '核对自制案例', 'FORMAT_READABLE 验收证据': 'UTF-8 可读', '来源类型': 'SELF_AUTHORED', '来源名称': '合成来源', '作者或机构': '虚构团队', '取得方式': '自制', '取得时间': date(-2), '出处凭据': 'synthetic-only', '许可证据': '虚构权利证据', '允许用途（逗号分隔）': 'EXTERNAL', '允许受众': 'consultants', '允许渠道': 'LOCAL', '允许地域': 'CN', '许可开始': date(-1), '许可结束': date(90) })
  return act<DeliverableVersion>(page, 'POST', /\/work-orders\/[^/]+\/deliverables$/, () => form.getByRole('button', { name: '冻结稿件并送审' }).click(), 201)
}

test('浏览器贯通成员、上传、CSV、版本审核、制作返工、整包领取、撤回和反馈', async ({ page, browser, request }, info) => {
  const sessions = new Sessions(browser, info, page)
  let root = ''
  const guides: { asset: string; version: AssetVersion }[] = []
  let plan: Plan
  let order: WorkOrder
  let release: ReleaseView
  let claim: ClaimView
  let oldDownload = ''
  try {
    await test.step('注册、创建空间，并通过成员页面分别配置五项业务职责与受众', async () => {
      await sessions.prepare(request)
      const workspace = await createWorkspace(page, '浏览器合成空间')
      root = `/api/v1/workspaces/${workspace.id}`
      await sessions.addMembers(workspace)
      await expect(page.getByRole('navigation', { name: '工作空间功能' })).not.toContainText('内容库')
      const operator = await sessions.page('operator')
      await expect(operator.getByRole('navigation', { name: '工作空间功能' })).not.toContainText('成员与权限')
      await expect(operator.getByRole('navigation', { name: '工作空间功能' }).getByRole('button', { name: '设置' })).toHaveCount(0)
    })

    await test.step('多文件上传、逐项失败和单项重试均由真实文件选择器完成', async () => {
      const operator = await sessions.page('operator')
      await navigate(operator, '上传记录')
      await operator.getByLabel('选择待上传文件').setInputFiles([
        { name: 'guide-one.txt', mimeType: 'text/plain', buffer: Buffer.from('第一份独立合成指南') },
        { name: 'guide-two.txt', mimeType: 'text/plain', buffer: Buffer.from('第二份独立合成指南') },
        { name: 'unknown-case.txt', mimeType: 'text/plain', buffer: Buffer.from('授权未知的合成案例') },
        { name: 'broken.txt', mimeType: 'text/plain', buffer: Buffer.from('') },
      ])
      await act<UploadBatch>(operator, 'POST', root + '/upload-batches', () => operator.getByRole('button', { name: '开始上传并预检' }).click(), 201)
      const queue = operator.locator('.table-panel').filter({ has: operator.getByRole('heading', { name: '上传队列', exact: true }) })
      const failed = row(queue, 'broken.txt')
      await expect(failed).toContainText('文件内容不能为空')
      await failed.getByLabel('选择 broken.txt 的重试文件').setInputFiles({ name: 'broken.txt', mimeType: 'text/plain', buffer: Buffer.from('已修正的合成文本') })
      await act<UploadJob>(operator, 'POST', root + '/upload-jobs/prepare', () => failed.getByRole('button', { name: '重试失败项' }).click(), 201)
      await expect(row(queue, 'broken.txt').filter({ hasText: '重试自' })).toContainText('待确认')
      await expect(row(queue, 'broken.txt').filter({ hasText: '文件内容不能为空' })).toHaveCount(1)
      await expect(row(queue, 'guide-one.txt')).toContainText('待确认')
    })

    await test.step('CSV 中文映射与四行对账：新建二、待补证据一、失败一', async () => {
      const operator = await sessions.page('operator')
      const csv = '编号,标题,类型,file_key,scenario_code,tags,source_label,license_ref,valid_from,valid_to\nGUIDE-ONE,浏览器指南一,guide,guide-one.txt,external,synthetic,合成自制,DEMO,2020-01-01,2099-01-01\nGUIDE-TWO,浏览器指南二,guide,guide-two.txt,external,synthetic,合成自制,DEMO,2020-01-01,2099-01-01\nUNKNOWN,浏览器授权未知案例,case,unknown-case.txt,external,,,,,\nMISSING,缺失文件,guide,missing.txt,external,synthetic,合成自制,DEMO,2020-01-01,2099-01-01\n'
      await operator.getByLabel('选择 CSV 导入文件').setInputFiles({ name: 'synthetic.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) })
      await operator.getByText('字段映射（可选，留空自动识别）', { exact: true }).click()
      await fill(operator, { '映射字段 external_key': '编号', '映射字段 title': '标题', '映射字段 type_code': '类型' })
      const preview = await act<ImportJobDetail>(operator, 'POST', root + '/import-jobs', () => operator.getByRole('button', { name: '解析 CSV 预览' }).click(), 201)
      expect(preview.totalRows).toBe(4)
      const errors = operator.getByRole('button', { name: '下载错误明细 CSV' })
      const previewErrors = (await downloadBytes(operator, errors)).toString()
      expect(previewErrors).toContain('FILE_NOT_FOUND')
      expect(previewErrors).toContain('UNKNOWN')
      expect(previewErrors).not.toContain('GUIDE-ONE')
      await expect(operator.getByRole('button', { name: '确认导入', exact: true })).toBeEnabled()
      const imported = await act<ImportJobDetail>(operator, 'POST', /\/import-jobs\/[^/]+\/confirm$/, () => operator.getByRole('button', { name: '确认导入', exact: true }).click())
      const finalErrors = (await downloadBytes(operator, errors)).toString()
      expect(finalErrors).toContain(imported.rows.find(row => row.resultStatus === 'PENDING_EVIDENCE')!.resultAssetId!)
      expect(finalErrors).toContain('MISSING')
      await operator.getByRole('button', { name: '查看导入历史' }).click()
      const history = operator.getByRole('region', { name: '导入历史' })
      await expect(history).toContainText('synthetic.csv')
      expect((await downloadBytes(operator, history.getByRole('button', { name: '下载该任务错误 CSV' }))).toString()).toBe(finalErrors)
      expect([imported.createdCount, imported.pendingEvidenceCount, imported.failedCount]).toEqual([2, 1, 1])
      await expect(operator.getByText(/共 4 行：新建 2、追加 0、关联 0、跳过 0、待补证据 1、失败 1/)).toBeVisible()
      await expect(operator.getByRole('button', { name: '确认导入', exact: true })).toHaveCount(0)
    })

    await test.step('两份指南由运营登记、独立审核人逐项通过、发布负责人核验并入库', async () => {
      const operator = await sessions.page('operator')
      const reviewer = await sessions.page('reviewer')
      const publisher = await sessions.page('publisher')
      for (const title of ['浏览器指南一', '浏览器指南二']) {
        const version = await registerVersion(operator, title, title + '完整许可 v2')
        await operator.locator('.version-panel').getByRole('combobox', { name: '独立审核人', exact: true }).selectOption({ label: sessions.accounts.reviewer.displayName })
        await act(operator, 'POST', /\/versions\/[^/]+\/submit$/, () => operator.locator('.version-panel').getByRole('button', { name: '送审此版本' }).click())
        const review = await openVersion(reviewer, title, version.id)
        await expect(review.getByRole('button', { name: '审核通过', exact: true })).toBeDisabled()
        for (const checkbox of await review.getByRole('group', { name: '逐项审核' }).getByRole('checkbox').all()) await checkbox.check()
        await review.getByLabel('审核结论或退回原因').fill('逐项核对合成指南')
        await act(reviewer, 'POST', /\/versions\/[^/]+\/review$/, () => review.getByRole('button', { name: '审核通过', exact: true }).click())
        const publication = await openVersion(publisher, title, version.id)
        await publication.getByLabel('许可核验依据').fill('核对虚构权属证据')
        await act(publisher, 'POST', /\/versions\/[^/]+\/license$/, () => publication.getByRole('button', { name: '许可核验通过', exact: true }).click())
        const form = publication.locator('form').filter({ has: publisher.getByRole('heading', { name: '核对发布范围' }) })
        await form.getByRole('combobox', { name: '用途', exact: true }).selectOption('EXTERNAL')
        await fill(form, { '受众': 'consultants', '渠道': 'LOCAL', '地域': 'CN', '使用开始': date(0), '使用结束': date(30) })
        const published = await act<AssetVersion>(publisher, 'POST', /\/versions\/[^/]+\/publish$/, () => form.getByRole('button', { name: '确认此版本入库' }).click())
        expect(published.status).toBe('PUBLISHED')
        guides.push({ asset: title, version: published })
      }
    })

    await test.step('页面创建两指南一案例计划，初始覆盖二、缺口一，再从缺口派单', async () => {
      const operator = await sessions.page('operator')
      plan = await createPlan(operator, '浏览器期中资料准备')
      for (const [code, title, quantity] of [['guide', '复习指南', '2'], ['case', '期中案例', '1']]) {
        await operator.getByRole('button', { name: '新增需求', exact: true }).click()
        const requirement = operator.locator('article.planning-form')
        await fill(requirement, { '稳定键': code!, '资料标题': title!, '资料类型': code!, '目标数量': quantity!, '交付截止': date(1), '验收项（逗号分隔）': 'CONTENT_CORRECT, FORMAT_READABLE', '修订原因': '固定合成需求' })
        await act(operator, 'POST', /\/requirements$/, () => requirement.getByRole('button', { name: '添加需求', exact: true }).click(), 201)
      }
      await act(operator, 'POST', /\/plans\/[^/]+\/activate$/, () => operator.getByRole('button', { name: '启用计划', exact: true }).click())
      const coverage = await act<CoverageView>(operator, 'POST', /\/coverage\/recalculate$/, () => operator.getByRole('button', { name: '重新计算覆盖' }).click())
      expect([coverage.run!.summary.requiredQuantity, coverage.run!.summary.eligibleQuantity, coverage.run!.summary.missingQuantity]).toEqual([3, 2, 1])
      await expect(operator.locator('.coverage-metrics')).toContainText('2 / 3')
      await row(operator.locator('.gap-table'), 'case').getByRole('button', { name: '创建制作单', exact: true }).click()
      await expect(operator.locator('[aria-busy="true"]')).toHaveCount(0)
      await expect(operator.getByRole('combobox', { name: '开放缺口', exact: true })).toHaveValue(coverage.gaps.find(gap => gap.stableKey === 'case')!.id)
      await fill(operator, { '目标标题': '浏览器案例补制', '格式要求': 'UTF-8 合成文本', '交付截止': date(0.5) })
      await operator.getByLabel('制作人（可留空待分派）').selectOption({ label: sessions.accounts.producer.displayName })
      await operator.getByRole('combobox', { name: '独立审核人', exact: true }).selectOption({ label: sessions.accounts.reviewer.displayName })
      order = await act<WorkOrder>(operator, 'POST', root + '/work-orders', () => operator.getByRole('button', { name: '创建并预占份额' }).click(), 201)
      expect(order.status).toBe('ASSIGNED')
      expect(order.title).toBe('浏览器案例补制')
    })

    await test.step('制作人接单、v1 退回、不同文件 v2 重交后通过，保留旧稿与原因', async () => {
      const producer = await sessions.page('producer')
      const reviewer = await sessions.page('reviewer')
      await openWorkOrder(producer)
      await act(producer, 'POST', /\/work-orders\/[^/]+\/accept$/, () => producer.getByRole('button', { name: '接单', exact: true }).click())
      for (const revision of [1, 2]) {
        await submitDeliverable(producer, revision)
        await expect(producer.getByRole('button', { name: '批准稿件' })).toHaveCount(0)
        await openWorkOrder(reviewer)
        const review = reviewer.locator('.review-form')
        await review.getByRole('combobox', { name: 'CONTENT_CORRECT', exact: true }).selectOption(revision === 1 ? 'ISSUE' : 'PASS')
        await review.getByRole('combobox', { name: 'FORMAT_READABLE', exact: true }).selectOption('PASS')
        await review.getByLabel('审核说明 / 退回原因').fill(revision === 1 ? '案例依据不足' : '逐项复核通过')
        await act(reviewer, 'POST', /\/deliverables\/[^/]+\/review$/, () => review.getByRole('button', { name: revision === 1 ? '退回修订' : '批准稿件' }).click())
        // 切回已挂载页面必须使用用户可见刷新，检验跨角色变更的实际读取路径。
        await producer.getByRole('button', { name: '刷新详情' }).click()
        if (revision === 1) {
          await expect(producer.locator('.deliverable-submit')).toBeVisible()
          await expect(producer.locator('.return-note')).toContainText('案例依据不足')
        }
      }
      const publisher = await sessions.page('publisher')
      await openWorkOrder(publisher)
      order = await act<WorkOrder>(publisher, 'POST', /\/work-orders\/[^/]+\/publish$/, () => publisher.getByRole('button', { name: '核验并发布入库' }).click())
      expect(order.status).toBe('PUBLISHED')
      await expect(publisher.locator('.deliverable-history')).toContainText('案例依据不足')
      await expect(publisher.locator('.deliverable-card')).toHaveCount(2)
    })

    await test.step('锁定三项版本、缺回执禁止开放、逐项核验后开放并实际领取下载', async () => {
      const operator = await sessions.page('operator')
      const publisher = await sessions.page('publisher')
      const consumer = await sessions.page('consumer')
      await navigate(operator, '内容分发')
      await operator.getByRole('button', { name: '创建发布清单', exact: true }).click()
      const form = operator.locator('form.release-form').filter({ has: operator.getByRole('heading', { name: '创建发布清单', exact: true }) })
      await form.getByLabel('来源计划').selectOption(plan.id)
      await fill(form, { '清单标题': '浏览器三项整包', '开放开始（Asia/Shanghai）': date(-0.01), '开放结束（Asia/Shanghai，不含此刻）': date(15), '修订说明': '两份指南和一份案例' })
      for (const [asset, version] of [...guides.map(guide => [guide.version.assetId, guide.version.id]), [order.stagingAssetId, order.publishedVersionId!]]) {
        await form.getByRole('combobox', { name: '资产', exact: true }).selectOption(asset!)
        await form.getByRole('combobox', { name: '版本', exact: true }).selectOption(version!)
        await form.getByRole('button', { name: '加入清单', exact: true }).click()
      }
      release = await act<ReleaseView>(operator, 'POST', root + '/releases', () => form.getByRole('button', { name: '保存草稿', exact: true }).click(), 201)
      await navigate(publisher, '内容分发')
      release = await act<ReleaseView>(publisher, 'POST', /\/releases\/[^/]+\/lock$/, () => publisher.getByRole('button', { name: '锁定清单' }).click())
      await expect(publisher.getByRole('button', { name: '开放领取' })).toBeDisabled()
      await navigate(consumer, '领取中心')
      await consumer.getByRole('button', { name: '领取目录', exact: true }).click()
      await expect(consumer.locator('.release-card')).toHaveCount(0)
      await expect(consumer.getByText('当前没有匹配你受众组的开放清单，或尚未到开放窗口。', { exact: true })).toBeVisible()
      for (const item of release.items) {
        const receipt = publisher.locator('form').filter({ has: publisher.getByRole('heading', { name: '人工登记渠道回执' }) })
        await receipt.getByRole('combobox', { name: '内容项', exact: true }).selectOption(item.id)
        await expect(receipt.getByRole('button', { name: '保存回执' })).toBeDisabled()
        await receipt.getByLabel('核验结论').selectOption('VERIFIED')
        await fill(receipt, { '目标身份': 'consultants-entry', '渠道入口': 'https://example.invalid/synthetic', '证据说明': '合成渠道核验记录', '补充说明': '人工核验' })
        await act(publisher, 'POST', /\/releases\/[^/]+\/receipts$/, () => receipt.getByRole('button', { name: '保存回执' }).click(), 201)
      }
      release = await act<ReleaseView>(publisher, 'POST', /\/releases\/[^/]+\/open$/, () => publisher.getByRole('button', { name: '开放领取' }).click())
      expect(release.status).toBe('OPEN')
      await navigate(consumer, '首页')
      await navigate(consumer, '领取中心')
      await consumer.getByRole('button', { name: '领取目录', exact: true }).click()
      await expect(consumer.locator('.catalog-item')).toHaveCount(3)
      claim = await act<ClaimView>(consumer, 'POST', /\/items\/[^/]+\/claims$/, () => consumer.locator('.catalog-item').filter({ hasText: '案例稿 v2' }).getByRole('button', { name: '领取', exact: true }).click(), 201)
      await consumer.getByRole('button', { name: '领取记录', exact: true }).click()
      await row(consumer, claim.title).getByRole('button', { name: '查看详情' }).click()
      const download = consumer.locator('.claim-detail').getByRole('button', { name: '下载', exact: true })
      expect(await downloadBytes(consumer, download)).toEqual(Buffer.from('合成案例第2版正文'))
      oldDownload = `${root}/claims/${claim.id}/files/${claim.files[0]!.fileId}/content`
      await act(consumer, 'POST', /\/claims\/[^/]+\/view$/, () => consumer.getByRole('button', { name: '记录查看' }).click())
      await consumer.getByPlaceholder('确认使用说明（可选）').fill('已用于虚构顾问培训')
      await act(consumer, 'POST', /\/claims\/[^/]+\/confirm-use$/, () => consumer.getByRole('button', { name: '确认已使用', exact: true }).click())
    })

    await test.step('新稿不替换清单；版本撤回后旧按钮重新鉴权，刷新显示失效与外部处置', async () => {
      const operator = await sessions.page('operator')
      await registerVersion(operator, '浏览器指南一', '浏览器指南一未审核 v3')
      const publisher = await sessions.page('publisher')
      await navigate(publisher, '首页')
      await navigate(publisher, '内容分发')
      await expect(publisher.locator('.release-summary')).toContainText('浏览器三项整包')
      await expect(publisher.locator('.release-summary')).not.toContainText('未审核 v3')
      const panel = await openVersion(publisher, order.title, order.publishedVersionId!)
      await panel.getByLabel('撤回原因', { exact: true }).fill('合成内容不适用')
      await expect(panel.getByRole('button', { name: '撤回此版本' })).toBeDisabled()
      await panel.getByRole('checkbox', { name: /已确认撤回/ }).check()
      await act(publisher, 'POST', /\/versions\/[^/]+\/withdraw$/, () => panel.getByRole('button', { name: '撤回此版本' }).click())
      const consumer = await sessions.page('consumer')
      await act(consumer, 'GET', oldDownload, () => consumer.locator('.claim-detail').getByRole('button', { name: '下载', exact: true }).click(), 403)
      await expect(consumer.getByRole('alert')).toBeVisible()
      await navigate(consumer, '首页')
      await navigate(consumer, '领取中心')
      await consumer.getByRole('button', { name: '领取记录', exact: true }).click()
      await expect(row(consumer, claim.title)).toContainText('已失效')
      await row(consumer, claim.title).getByRole('button', { name: '查看详情' }).click()
      await expect(consumer.locator('.claim-detail')).toContainText('已失效')
      // 失效详情按当前权限可能不再返回文件；无论是否展示文件，都不能保留可点击的下载入口。
      await expect(consumer.locator('.claim-detail').locator('button:enabled').filter({ hasText: /^下载$/ })).toHaveCount(0)
      await navigate(publisher, '内容分发')
      await expect(publisher.getByText('待处置', { exact: true })).toHaveCount(3)
    })

    await test.step('从领取提交反馈，转下一轮不自动关闭，关闭须结果且重开保留历史', async () => {
      const operator = await sessions.page('operator')
      const next = await createPlan(operator, '浏览器下一轮计划', true)
      const consumer = await sessions.page('consumer')
      await navigate(consumer, '反馈与统计')
      await consumer.getByRole('button', { name: '登记反馈', exact: true }).click()
      await consumer.getByLabel('从领取记录带入').selectOption(claim.id)
      await fill(consumer, { '使用场景': '浏览器顾问复习培训', '反馈内容': '内容不适用，请下一轮修订' })
      const feedback = await act<FeedbackDetail>(consumer, 'POST', root + '/feedback', () => consumer.getByRole('button', { name: '提交反馈', exact: true }).click(), 201)
      expect(feedback.feedback.assetVersionId).toBe(order.publishedVersionId)
      await navigate(operator, '反馈与统计')
      await operator.getByRole('button', { name: /浏览器顾问复习培训/ }).click()
      await operator.getByRole('button', { name: '转为后续行动', exact: true }).click()
      const action = operator.locator('form.feedback-action-form').filter({ has: operator.getByRole('heading', { name: '转为后续行动' }) })
      await action.getByLabel('行动类型').selectOption('NEXT_ROUND')
      await action.getByLabel('下一轮计划').selectOption(next.id)
      await fill(action, { '需求标题': '下一轮修订案例', '资料类型': 'case', '数量': '1', '需求截止时间': date(20), '行动说明': '转下一轮修订' })
      const acted = await act<FeedbackDetail>(operator, 'POST', /\/feedback\/[^/]+\/actions$/, () => action.getByRole('button', { name: '登记行动' }).click())
      expect(acted.feedback.status).toBe('ACTIONED')
      expect(acted.actions[0]!.requirementId).toBeTruthy()
      const closing = operator.locator('form').filter({ has: operator.getByRole('heading', { name: '关闭反馈', exact: true }) })
      await expect(closing.getByRole('button', { name: '关闭', exact: true })).toBeDisabled()
      await closing.getByPlaceholder('关闭结果、证据或交付物').fill('已登记下一轮并明确交付依据')
      await act(operator, 'POST', /\/feedback\/[^/]+\/close$/, () => closing.getByRole('button', { name: '关闭', exact: true }).click())
      await operator.getByPlaceholder('重开理由').fill('继续核对下一轮交付')
      const reopened = await act<FeedbackDetail>(operator, 'POST', /\/feedback\/[^/]+\/reopen$/, () => operator.getByRole('button', { name: '重开', exact: true }).click())
      expect(reopened.feedback.status).toBe('OPEN')
      expect(reopened.actions).toHaveLength(1)
      await operator.getByRole('button', { name: '统计分析' }).click()
      await expect(operator.getByRole('region', { name: '反馈统计报表' })).toContainText('浏览器顾问复习培训')
      await operator.getByRole('button', { name: '业务导出' }).click()
      await operator.getByRole('button', { name: '生成导出摘要' }).click()
      const exported = await downloadBytes(operator, operator.getByRole('button', { name: '下载 JSON 摘要' }))
      expect(JSON.parse(exported.toString()).workspaceId).toBe(root.split('/').at(-1))
      const details = JSON.parse((await downloadBytes(operator, operator.getByRole('button', { name: '下载业务明细 JSON' }))).toString())
      expect(details.workspaceId).toBe(root.split('/').at(-1))
      expect(details.releaseItems).toHaveLength(3)
      expect(details.workOrders).toHaveLength(1)
      expect(details.feedbacks[0].status).toBe('OPEN')
      expect(details.members).toBeUndefined()
      expect(details.auditEvents).toBeUndefined()
      await expect(operator.getByRole('main')).toBeVisible()
      expect(await operator.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    })
  } finally {
    await sessions.finish()
  }
})
