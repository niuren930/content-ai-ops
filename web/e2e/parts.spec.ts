import { createHash } from 'node:crypto'
import { test, expect } from '@playwright/test'
import type { UploadJob } from '../src/types/api'
import { Sessions, act, createWorkspace, navigate, row } from './support'

/** 限制真实上行网速以留出暂停时间，原始请求和服务器响应不作替换。 */
test('分片暂停后刷新，拒绝同名同大小的其他原件，正确原件只补缺片', async ({ page, browser, request }, info) => {
  const sessions = new Sessions(browser, info, page)
  try {
    await sessions.prepare(request)
    const space = await createWorkspace(page, '续传验收')
    await sessions.addMembers(space)
    const uploader = await sessions.page('operator')
    await navigate(uploader, '上传记录')
    const partSize = 4 * 1024 * 1024
    const file = { name: 'resume.txt', mimeType: 'text/plain', buffer: Buffer.alloc(2 * partSize, 'a') }
    await uploader.getByLabel('选择待上传文件').setInputFiles(file)
    const network = await uploader.context().newCDPSession(uploader)
    await network.send('Network.enable')
    const conditions = { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: 1024 * 1024 }
    await network.send('Network.emulateNetworkConditions', conditions)
    const first = uploader.waitForResponse(response => response.url().endsWith('/parts/0'))
    await uploader.getByRole('button', { name: '开始上传并预检' }).click()
    expect((await first).status()).toBe(200)
    await uploader.getByRole('button', { name: '暂停上传' }).click()
    await expect(uploader.getByRole('button', { name: '继续队列' })).toBeEnabled()
    await expect(uploader.locator('.transfer')).toContainText('已保存 4.0 MB')
    await network.send('Network.emulateNetworkConditions', { ...conditions, uploadThroughput: -1 })
    await uploader.reload()
    await navigate(uploader, '上传记录')
    const record = row(uploader.locator('.job-panel'), file.name)
    await expect(record).toContainText('已保存 4.0 MB / 8.0 MB')
    const input = record.getByLabel('重新选择原文件 ' + file.name)
    const resume = record.getByRole('button', { name: '继续上传' })
    const wrong = Buffer.from(file.buffer)
    wrong[wrong.length - 1] = 98
    await input.setInputFiles({ ...file, buffer: wrong })
    await act(uploader, 'POST', /\/parts$/, () => resume.click(), 409)
    await expect(uploader.locator('.transfer')).toContainText('所选文件与原任务不一致')
    await input.setInputFiles(file)
    const result = await act<UploadJob>(uploader, 'POST', /\/parts\/complete$/, () => resume.click())
    expect(result.sha256).toBe(createHash('sha256').update(file.buffer).digest('hex'))
    expect(result.status).toBe('READY_FOR_CONFIRM')
    await expect(record).toHaveCount(1)
    await expect(record).toContainText('待确认')
    const posts = sessions.requests.filter(item => item.method === 'POST').map(item => item.path)
    expect(posts.filter(path => path.endsWith('/prepare'))).toHaveLength(1)
    expect(posts.filter(path => /\/parts\/\d+$/.test(path))).toEqual([0, 1].map(number =>
      '/api/v1/workspaces/' + space.id + '/upload-jobs/' + result.id + '/parts/' + number))
    expect(posts.filter(path => /\/(cancel|interrupt|confirm)$/.test(path))).toEqual([])
  } finally { await sessions.finish() }
})
