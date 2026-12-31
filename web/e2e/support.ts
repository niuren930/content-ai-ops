import { expect, type Browser, type BrowserContext, type Locator, type Page, type TestInfo, type APIRequestContext } from '@playwright/test'
import { readFile } from 'node:fs/promises'
import { localInWorkspace } from '../src/api/time'
import type { Member, Workspace, LoginResponse } from '../src/types/api'

/** 只在新建验收数据库中使用的合成密码，不写入脱敏请求记录。 */
export const PASSWORD = 'Synthetic-Browser-Only-2026!'
/** 六种职责保持分离，所有者不默认拥有内容权限。 */
export const roles = { admin: 'OWNER', operator: 'OPERATOR', producer: 'PRODUCER', reviewer: 'REVIEWER', publisher: 'PUBLISHER', consumer: 'CONSUMER' } as const
/** 页内操作与独立浏览器上下文使用同一身份名称。 */
export type Actor = keyof typeof roles
/** 合成账号不保存登录令牌；业务角色通过成员页面设置。 */
export interface Account { /** 虚构登录名。 */ username: string; /** 页面可见身份名。 */ displayName: string }
/** HTTP 证据只保存请求定位信息。 */
interface RequestEvidence { /** 方法。 */ method: string; /** 路径。 */ path: string; /** 响应码。 */ status: number; /** 请求标识。 */ requestId: string; /** 后台链路标识。 */ traceId: string }

/** 同一场景固定时刻，避免长流程后开放结束越过已冻结的计划边界。 */
const scenarioTime = Date.now()
/** 以空间的 Asia/Shanghai 时区生成分钟精度表单值，天数可为负或小数。 */
export function date(days: number) { return localInWorkspace(new Date(scenarioTime + days * 86_400_000).toISOString(), 'Asia/Shanghai').slice(0, 16) }

/** 每次业务表单提交前后检查整页宽度，宽表格只能在自己的滚动区域内展开。 */
async function verifyViewport(page: Page) {
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth),
    { message: '当前业务表单不得使整页横向溢出' }).toBeLessThanOrEqual(0)
}

/** 捕获真实页面发出的对应请求，既验证状态码也保留失败 trace_id，不拦截或伪造响应。 */
export async function act<T>(page: Page, method: string, pathname: string | RegExp, operation: () => Promise<unknown>, status = 200): Promise<T> {
  await verifyViewport(page)
  const pending = page.waitForResponse(response => response.request().method() === method &&
    (typeof pathname === 'string' ? new URL(response.url()).pathname === pathname : pathname.test(new URL(response.url()).pathname)))
  const [, response] = await Promise.all([operation(), pending])
  const headers = response.headers()
  expect(response.status(), `${method} ${new URL(response.url()).pathname} trace_id=${headers['x-trace-id'] ?? 'unknown'}`).toBe(status)
  const envelope = await response.json() as { data: T }
  // HTTP 完成后页面仍会重读并重置表单，须等可见忙状态结束再填写下一项。
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0)
  await verifyViewport(page)
  return envelope.data
}

/** 选择业务导航并等待正文切换，禁止通过改 Vue 内部状态跳过交互。 */
export async function navigate(page: Page, name: string) {
  // 跨角色操作后使用页面已有刷新入口获取当前权限和资产，不能假设旧列表自动同步。
  const refresh = page.getByRole('button', { name: '刷新工作空间', exact: true })
  if (await refresh.isVisible()) {
    await refresh.click()
    await expect(page.getByRole('main')).toHaveAttribute('aria-busy', 'false')
  }
  const menu = page.getByRole('navigation', { name: '工作空间功能' })
  const settings = ['系统设置', '成员与权限', '审计记录'].includes(name)
  if (settings) await menu.getByRole('button', { name: '设置', exact: true }).click()
  const section = settings ? page.getByRole('navigation', { name: '空间设置' }) : menu
  const target = section.getByRole('button', { name, exact: true })
  const more = menu.getByRole('button', { name: '更多', exact: true })
  if (!await target.isVisible() && await more.isVisible()) await more.click()
  await target.click()
  await expect(section.locator('button[aria-current="page"]')).toHaveText(name)
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0)
}

/** 使用可见用户名与密码表单登录，不注入 localStorage 或预置浏览器会话。 */
export async function login(page: Page, account: Account) {
  await page.goto('/')
  await page.getByLabel('用户名', { exact: true }).fill(account.username)
  await page.getByLabel('密码', { exact: true }).fill(PASSWORD)
  await act<LoginResponse>(page, 'POST', '/api/v1/auth/login', () => page.getByRole('button', { name: '登录', exact: true }).last().click())
  await expect(page.getByRole('main')).toBeVisible()
  await expect(page.getByRole('main')).toHaveAttribute('aria-busy', 'false')
}

/** 使用真实注册表单覆盖首次进入路径；其余账号仅在测试准备阶段注册。 */
export async function register(page: Page, account: Account) {
  await page.goto('/')
  await page.getByRole('button', { name: '注册', exact: true }).click()
  await page.getByLabel('用户名', { exact: true }).fill(account.username)
  await page.getByLabel('显示名称', { exact: true }).fill(account.displayName)
  await page.getByLabel('密码', { exact: true }).fill(PASSWORD)
  await act(page, 'POST', '/api/v1/auth/register', () => page.getByRole('button', { name: '创建账号', exact: true }).click(), 201)
  await expect(page.getByRole('status')).toContainText('注册')
  await login(page, account)
}

/** 通过首页创建空间，返回真实响应身份用于后续页面选择及证据关联。 */
export async function createWorkspace(page: Page, name: string) {
  if (await page.locator('.first-use').isVisible()) await expect(page.getByRole('heading', { name: '你想怎么开始？' })).toBeVisible()
  else await navigate(page, '首页')
  const expand = page.locator('.space-create:not([open]) > summary')
  if (await expand.isVisible()) await expand.click()
  await page.getByLabel('工作空间名称').fill(name)
  await page.locator('.creation-fields').getByLabel('工作空间时区').selectOption('Asia/Shanghai')
  await page.getByRole('button', { name: '企业治理', exact: true }).click()
  const workspace = await act<Workspace>(page, 'POST', '/api/v1/workspaces', () => page.getByRole('button', { name: '创建', exact: true }).click(), 201)
  await expect(page.getByRole('main')).toHaveAttribute('aria-busy', 'false')
  await expect(page.locator('.topbar h2')).toHaveText(name)
  return workspace
}

/** 页面可见输入都经原生表单填写，字段名称相同时通过业务容器限定。 */
export async function fill(container: Page | Locator, fields: Record<string, string>) {
  for (const [name, value] of Object.entries(fields)) await container.getByLabel(name, { exact: true }).fill(value)
}

/** 查询业务表格的一行，不依赖后端生成顺序或任意行号。 */
export function row(container: Page | Locator, title: string) { return container.getByRole('row').filter({ hasText: title }) }

/** 按内容验证下载，不能仅以下载事件触发当作受控文件访问通过。 */
export async function downloadBytes(page: Page, button: Locator) {
  const pending = page.waitForEvent('download')
  await button.click()
  const download = await pending
  expect(await download.failure()).toBeNull()
  return readFile((await download.path())!)
}

/** 管理多角色会话、未处理异常和真实 HTTP 追踪；每个会话使用独立浏览器上下文。 */
export class Sessions {
  /** 当前场景所有角色页面。 */
  readonly pages = new Map<Actor, Page>()
  /** 最终写入报告的脱敏网络证据。 */
  readonly requests: RequestEvidence[] = []
  /** 未捕获页面异常必须使测试失败。 */
  readonly errors: string[] = []
  /** 仅管理本测试新建的上下文。 */
  private readonly contexts: BrowserContext[] = []
  /** 工作空间内的固定虚构身份。 */
  readonly accounts: Record<Actor, Account>

  /** 创建每个测试独立的账号命名空间，桌面与窄屏不共享业务数据。 */
  constructor(private readonly browser: Browser, private readonly info: TestInfo, private readonly primary: Page) {
    const prefix = `${info.project.name}_${info.testId.slice(-8)}_${Date.now()}`
    this.accounts = Object.fromEntries(Object.keys(roles).map(role => [role, { username: `${prefix}_${role}`, displayName: `合成${role}` }])) as Record<Actor, Account>
    this.pages.set('admin', primary)
    this.observe(primary)
  }

  /** 只记录路径和服务端实际标识，不保存请求头、令牌、密码及正文。 */
  observe(page: Page) {
    page.on('pageerror', error => this.errors.push(error.message))
    page.on('response', response => {
      if (!new URL(response.url()).pathname.startsWith('/api/')) return
      const headers = response.headers()
      this.requests.push({ method: response.request().method(), path: new URL(response.url()).pathname,
        status: response.status(), requestId: headers['x-request-id'] ?? 'unknown', traceId: headers['x-trace-id'] ?? 'unknown' })
    })
  }

  /** 准备除所有者以外的虚构账号；成员添加、角色及受众配置仍必须通过页面完成。 */
  async prepare(request: APIRequestContext) {
    for (const actor of Object.keys(roles) as Actor[]) {
      if (actor === 'admin') continue
      const response = await request.post('/api/v1/auth/register', { data: { ...this.accounts[actor], password: PASSWORD } })
      expect(response.status()).toBe(201)
    }
    await register(this.primary, this.accounts.admin)
  }

  /** 通过真实成员表单绑定一项职责，不额外授予组合角色以绕过页面缺失。 */
  async addMembers(workspace: Workspace) {
    const page = this.primary
    await navigate(page, '成员与权限')
    for (const actor of Object.keys(roles) as Actor[]) {
      if (actor === 'admin') continue
      await page.getByRole('button', { name: '添加已有账号', exact: true }).click()
      const memberForm = page.locator('form').filter({ has: page.getByRole('heading', { name: '添加已有账号' }) })
      await memberForm.getByLabel('用户名', { exact: true }).fill(this.accounts[actor].username)
      for (const checkbox of await memberForm.getByRole('checkbox').all()) await checkbox.uncheck()
      await memberForm.locator(`input[value="${roles[actor]}"]`).check()
      await act<Member>(page, 'POST', `/api/v1/workspaces/${workspace.id}/members`, () => memberForm.getByRole('button', { name: '添加成员', exact: true }).click(), 201)
      await expect(row(page, this.accounts[actor].username)).toBeVisible()
    }
    await row(page, this.accounts.consumer.username).getByRole('button', { name: '配置角色与状态' }).click()
    await page.getByRole('button', { name: '受众组', exact: true }).click()
    await page.getByLabel('内容受众组', { exact: true }).fill('consultants')
    await act(page, 'PUT', /\/members\/[^/]+\/audiences$/, () => page.getByRole('button', { name: '仅保存受众组' }).click())
  }

  /** 为一项业务职责打开独立页面，保留其他会话以检验真实并发撤权与旧入口。 */
  async page(actor: Actor) {
    const existing = this.pages.get(actor)
    if (existing) return existing
    const context = await this.browser.newContext({ baseURL: this.info.project.use.baseURL,
      viewport: this.info.project.use.viewport, locale: 'zh-CN', timezoneId: 'UTC', acceptDownloads: true })
    this.contexts.push(context)
    const page = await context.newPage()
    this.observe(page)
    this.pages.set(actor, page)
    await login(page, this.accounts[actor])
    return page
  }

  /** 保存成功/失败证据并关闭本轮上下文；未捕获异常与服务端 5xx 都视为失败。 */
  async finish() {
    await this.info.attach('requests.json', { body: JSON.stringify(this.requests, null, 2), contentType: 'application/json' })
    for (const [actor, page] of this.pages) {
      if (!page.isClosed()) await this.info.attach(`${actor}.png`, { body: await page.screenshot({ fullPage: true }), contentType: 'image/png' })
    }
    // Playwright Test 统一记录全部上下文的轨迹，避免手工 stop 与自动收尾重复。
    for (const context of this.contexts) await context.close()
    expect(this.errors, '浏览器不得存在未处理异常').toEqual([])
    expect(this.requests.filter(request => request.status >= 500), '真实接口不得返回 5xx').toEqual([])
  }
}
