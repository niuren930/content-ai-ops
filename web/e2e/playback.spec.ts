import { test, expect, type Page } from '@playwright/test'
import { Sessions, act, createWorkspace, navigate, row } from './support'

/** 固定码率的静音测试帧，足够长以验证跳到尚未缓冲的位置。 */
function silentAudio() {
  const frame = Buffer.alloc(417)
  frame.set([0xff, 0xfb, 0x90, 0])
  return Buffer.concat(Array<Buffer>(9000).fill(frame))
}

/** 用浏览器自己的编码器录制无声的测试色块，避免依赖系统编码工具或外部样例。 */
async function sampleVideo(page: Page) {
  const base64 = await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    canvas.width = 320
    canvas.height = 180
    const ctx = canvas.getContext('2d')!
    const stream = canvas.captureStream(15)
    const recorder = new MediaRecorder(stream, { mimeType: 'video/mp4;codecs=vp9' })
    const result = new Promise<string>((resolve, reject) => {
      recorder.onerror = () => reject(new Error('合成视频录制失败'))
      recorder.ondataavailable = async event => resolve(btoa(Array.from(new Uint8Array(await event.data.arrayBuffer()), n => String.fromCharCode(n)).join('')))
    })
    recorder.start()
    for (let i = 0; i < 20; i++) {
      ctx.fillStyle = '#233c77'
      ctx.fillRect(0, 0, 320, 180)
      ctx.fillStyle = '#ffffff'
      ctx.fillRect(10 + i * 10, 80, 60, 20)
      await new Promise(resolve => setTimeout(resolve, 80))
    }
    recorder.stop()
    for (const track of stream.getTracks()) track.stop()
    return result
  })
  return Buffer.from(base64, 'base64')
}

/** 以真实原生播放器验证首段、定位、关闭和停用后的旧地址。 */
test('音视频按需读取，跳到未缓冲位置并在停用后拒绝续播', async ({ page, browser, request }, info) => {
  const sessions = new Sessions(browser, info, page)
  try {
    await sessions.prepare(request)
    const space = await createWorkspace(page, '媒体教学')
    await sessions.addMembers(space)
    const reader = await sessions.page('operator')
    await navigate(reader, '上传记录')
    const audio = silentAudio()
    const video = await sampleVideo(reader)
    await reader.getByLabel('选择待上传文件').setInputFiles([
      { name: 'training.mp3', mimeType: 'audio/mpeg', buffer: audio },
      { name: 'display.mp4', mimeType: 'video/mp4', buffer: video },
    ])
    await act(reader, 'POST', '/api/v1/workspaces/' + space.id + '/upload-batches', () => reader.getByRole('button', { name: '上传并新建草稿' }).click(), 201)
    await expect(reader.locator('.transfer')).toContainText('已处理 2 / 2')
    await navigate(reader, '内容库')
    const dialog = reader.getByRole('dialog', { name: '资产文件预览' })
    const ranges: string[] = []
    reader.on('response', response => {
      if (response.status() === 206 && new URL(response.url()).pathname.endsWith('/playback')) ranges.push(response.headers()['content-range']!)
    })
    await reader.getByRole('button', { name: '预览 training', exact: true }).click()
    const track = dialog.locator('audio')
    await expect(track).toBeVisible()
    await expect.poll(() => track.evaluate((el: HTMLAudioElement) => el.duration)).toBeGreaterThan(210)
    const address = await track.evaluate((el: HTMLAudioElement) => el.src)
    expect(new URL(address).searchParams.has('satoken')).toBe(false)
    expect(ranges).toContain('bytes 0-0/' + audio.length)
    expect(ranges).toContain('bytes 0-1048575/' + audio.length)
    await track.evaluate((el: HTMLAudioElement) => { el.currentTime = 200 })
    await expect.poll(() => track.evaluate((el: HTMLAudioElement) => !el.seeking && el.readyState >= 2 && el.currentTime >= 199)).toBe(true)
    expect(ranges.some(value => Number(value.split(' ')[1].split('-')[0]) > 2 * 1024 * 1024)).toBe(true)
    await track.evaluate((el: HTMLAudioElement) => el.play())
    await expect.poll(() => track.evaluate((el: HTMLAudioElement) => el.currentTime)).toBeGreaterThan(200.1)
    await dialog.getByRole('button', { name: '关闭预览' }).click()
    await expect(track).toHaveCount(0)
    await reader.getByRole('button', { name: '预览 display', exact: true }).click()
    const movie = dialog.locator('video')
    await expect(movie).toBeVisible()
    await movie.evaluate((el: HTMLVideoElement) => el.play())
    await expect.poll(() => movie.evaluate((el: HTMLVideoElement) => el.videoWidth)).toBe(320)
    await expect.poll(() => movie.evaluate((el: HTMLVideoElement) => el.currentTime)).toBeGreaterThan(0.1)
    await dialog.getByRole('button', { name: '关闭预览' }).click()
    expect(sessions.requests.some(item => item.path.endsWith('/preview'))).toBe(false)
    await navigate(page, '成员与权限')
    await row(page, sessions.accounts.operator.displayName).getByRole('button', { name: '配置角色与状态', exact: true }).click()
    await page.getByRole('combobox', { name: '成员状态', exact: true }).selectOption('DISABLED')
    await page.getByRole('checkbox', { name: /确认停用/ }).check()
    await act(page, 'PUT', /\/members\/[^/]+$/, () => page.getByRole('button', { name: '保存配置', exact: true }).click())
    expect(await reader.evaluate(async url => (await fetch(url, { headers: { Range: 'bytes=1048576-' } })).status, address)).toBe(403)
    await reader.getByRole('button', { name: '预览 training', exact: true }).click()
    await expect(dialog.getByRole('alert')).toBeVisible()
    await expect(track).toHaveCount(0)
  } finally { await sessions.finish() }
})
