import { describe, expect, it, vi } from 'vitest'
import { createHash, webcrypto } from 'node:crypto'
import { PlatformApi } from './platform'
import { ApiClient } from './client'
import { hashParts, partBytes, sendParts } from './uploadParts'
import type { UploadJob } from '../types/api'

/** 用真实二进制切片和模拟进度回执检查客户端补传边界。 */
const file = new File([new Uint8Array(partBytes), 'end'], 'handbook.txt')
/** 已取得任务、收到末片，首片缺失。 */
const job = { id: 'job', status: 'UPLOADING', originalName: file.name, declaredSizeBytes: file.size, receivedPartBytes: 3 } as UploadJob
/** 整份清单由服务端校验，测试只关注进度与编号。 */
const hashes = ['a'.repeat(64), 'b'.repeat(64)]
/** 末片先到时不能假定前几片已收。 */
const progress = { jobId: job.id, partBytes, totalBytes: file.size, received: [1], receivedBytes: 3 }

/** jsdom 缺少部分 Blob 方法，给原生表单切片补上与测试原件一致的字节读取。 */
function resumableFile() {
  const bytes = new Uint8Array(file.size)
  bytes.set([101, 110, 100], partBytes)
  const original = new File([bytes], file.name)
  const slice = original.slice.bind(original)
  original.slice = (start, end) => Object.assign(slice(start, end), {
    arrayBuffer: async () => bytes.slice(start, end).buffer,
  })
  return original
}

describe('补传分片', () => {
  it('分片网络异常只读核对原任务，重新提交时复用完整摘要，合并回执丢失后不重复写入', async () => {
    vi.stubGlobal('crypto', webcrypto)
    try {
      const original = resumableFile()
      const client = new ApiClient()
      const api = new PlatformApi(client)
      const ready = { ...job, status: 'READY_FOR_CONFIRM', fileId: 'original' }
      const request = vi.spyOn(client, 'request')
        .mockResolvedValueOnce(progress).mockResolvedValueOnce(job)
        .mockResolvedValueOnce({ ...progress, received: [0, 1], receivedBytes: original.size })
        .mockRejectedValueOnce(new Error('合并回执丢失')).mockResolvedValueOnce(ready)
      const upload = vi.spyOn(client, 'upload').mockRejectedValueOnce(new Error('分片网络中断'))
      const transfer = () => api.uploadJob('space', original, 'batch', { resumeJob: job })
      await expect(transfer()).rejects.toThrow('分片网络中断')
      await expect(transfer()).resolves.toEqual(ready)
      const root = '/workspaces/space/upload-jobs/job'
      expect(request.mock.calls.map(call => call[0])).toEqual([root + '/parts', root, root + '/parts', root + '/parts/complete', root])
      expect(upload.mock.calls.map(call => call[0])).toEqual([root + '/parts/0'])
      const manifest = JSON.stringify({ hashes: [createHash('sha256').update(new Uint8Array(partBytes)).digest('hex'), createHash('sha256').update('end').digest('hex')] })
      expect(request.mock.calls[0][1]?.body).toBe(manifest)
      expect(request.mock.calls[2][1]?.body).toBe(manifest)
    } finally { vi.unstubAllGlobals() }
  })

  it('以真实片号补齐缺口，按原始字节展示进度并等待合并', async () => {
    const client = new ApiClient()
    const request = vi.spyOn(client, 'request').mockResolvedValueOnce(progress).mockResolvedValueOnce({ status: 'READY_FOR_CONFIRM' })
    const upload = vi.spyOn(client, 'upload').mockImplementation(async (_path, body, options) => {
      expect((body.get('file') as File).size).toBe(partBytes)
      options?.onProgress?.(51, 102)
      return null
    })
    const onProgress = vi.fn()
    const onPartStage = vi.fn()
    await expect(sendParts(client, '/job', job, file, hashes, { onProgress, onPartStage }, 'trace')).resolves.toEqual({ status: 'READY_FOR_CONFIRM' })
    expect(request.mock.calls.map(call => call[0])).toEqual(['/job/parts', '/job/parts/complete'])
    expect(upload.mock.calls.map(call => call[0])).toEqual(['/job/parts/0'])
    expect(onProgress.mock.calls).toEqual([[3, file.size], [3 + partBytes / 2, file.size], [file.size, file.size]])
    expect(onPartStage).toHaveBeenLastCalledWith('MERGING', file.size)
  })

  it('异步收到最后一片时若已暂停，保留断点且不启动合并', async () => {
    const client = new ApiClient()
    const request = vi.spyOn(client, 'request').mockResolvedValue(progress)
    const controller = new AbortController()
    vi.spyOn(client, 'upload').mockImplementation(async () => { controller.abort(); return null })
    await expect(sendParts(client, '/job', job, file, hashes, { signal: controller.signal }, 'trace')).rejects.toMatchObject({ name: 'AbortError' })
    expect(request).toHaveBeenCalledTimes(1)
  })

  it.each([{ jobId: 'other' }, { receivedBytes: 0 }, { received: [2] }, { received: [1, 1] }, { partBytes: 1 }])('异常进度不能跳过或提交分片 %j', async change => {
    const client = new ApiClient()
    const request = vi.spyOn(client, 'request').mockResolvedValue({ ...progress, ...change })
    const upload = vi.spyOn(client, 'upload')
    await expect(sendParts(client, '/job', job, file, hashes, {}, 'trace')).rejects.toThrow('分片')
    expect(upload).not.toHaveBeenCalled()
    expect(request).toHaveBeenCalledTimes(1)
  })

  it('重选时先检查原件名称和真实大小，拒绝超出协议的文件', async () => {
    await expect(hashParts(new File(['end'], file.name), { resumeJob: job })).rejects.toThrow('文件名或大小不符')
    await expect(hashParts(new File([file], 'other.txt'), { resumeJob: job })).rejects.toThrow('文件名或大小不符')
    await expect(hashParts({ size: partBytes * 4096 + 1 } as File, {})).rejects.toThrow('16 GiB')
  })
})
