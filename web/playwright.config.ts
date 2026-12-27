import { defineConfig } from '@playwright/test'
import { readFileSync } from 'node:fs'
import path from 'node:path'

/** 只能由隔离启动器传入地址，禁止默认指向正在运行的业务服务。 */
const fixturePath = process.env.CONTENT_AI_OPS_BROWSER_FIXTURE
if (!fixturePath) throw new Error('请使用 npm run test:browser 启动隔离浏览器验收')
/** 启动器生成的合成环境信息，不包含用户令牌。 */
const fixture = JSON.parse(readFileSync(fixturePath, 'utf8')) as { webUrl: string; artifacts: string }
if (new URL(fixture.webUrl).hostname !== '127.0.0.1') throw new Error('浏览器验收仅允许本机隔离地址')

export default defineConfig({
  // 真实浏览器测试独立于 src 下的组件回归；一次仅运行一个场景，失败不自动重试。
  testDir: './e2e', fullyParallel: false, workers: 1, retries: 0, forbidOnly: true,
  // 单场景最多 360000 毫秒，全轮最多 1080000 毫秒；超时失败，不跳过剩余检查。
  timeout: 360_000, globalTimeout: 1_080_000,
  // 断言与动作最多等待 15000 毫秒，页面导航最多 30000 毫秒。
  expect: { timeout: 15_000 },
  outputDir: path.join(fixture.artifacts, 'results'),
  reporter: [['list'], ['json', { outputFile: path.join(fixture.artifacts, 'playwright-report.json') }],
    ['html', { outputFolder: path.join(fixture.artifacts, 'html-report'), open: 'never' }]],
  use: {
    baseURL: fixture.webUrl, browserName: 'chromium', locale: 'zh-CN', timezoneId: 'UTC',
    acceptDownloads: true, trace: 'on', screenshot: 'only-on-failure',
    actionTimeout: 15_000, navigationTimeout: 30_000,
    // 仅本机已有浏览器版本不匹配时显式覆盖；CI 使用锁定依赖自带的 Chromium。
    launchOptions: process.env.CONTENT_AI_OPS_BROWSER_EXECUTABLE
      ? { executablePath: process.env.CONTENT_AI_OPS_BROWSER_EXECUTABLE } : {},
  },
  projects: [
    { name: 'desktop', use: { viewport: { width: 1280, height: 900 } } },
    { name: 'narrow', use: { viewport: { width: 320, height: 900 } } },
  ],
})
