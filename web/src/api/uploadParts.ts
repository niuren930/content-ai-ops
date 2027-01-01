import type { ApiClient } from './client'
import type { UploadJob, UploadTransferOptions } from '../types/api'

/** 与服务端分片协议一致，小文件保留原单次上传。 */
export const partBytes = 4 * 1024 * 1024
/** 协议限制清单长度，空间和部署还可进一步缩小单文件上限。 */
const maxParts = 4096

/** 服务端按已验证的完整片返回进度。 */
interface PartProgress {
  /** 当前任务身份。 */
  jobId: string
  /** 标准片长度，单位字节。 */
  partBytes: number
  /** 原件总字节数。 */
  totalBytes: number
  /** 已确认的片号，从零开始。 */
  received: number[]
  /** 已确认的总字节数。 */
  receivedBytes: number
}

/** 顺序读取原件，每次只为单片计算摘要，未传部分也绑定到原任务。 */
export async function hashParts(file: File, options: UploadTransferOptions) {
  const job = options.resumeJob
  if (job && (file.name !== job.originalName || file.size !== job.declaredSizeBytes)) throw new Error('文件名或大小不符，请重新选择原文件')
  if (file.size > partBytes * maxParts) throw new Error('单个分片上传任务最多支持 16 GiB')
  if (!crypto.subtle) throw new Error('大文件上传需要安全连接，请通过 HTTPS 或本机地址访问')
  options.onPartStage?.('HASHING', job?.receivedPartBytes ?? 0)
  const hashes: string[] = []
  for (let start = 0; start < file.size; start += partBytes) {
    options.signal?.throwIfAborted()
    const digest = await crypto.subtle.digest('SHA-256', await file.slice(start, start + partBytes).arrayBuffer())
    hashes.push(Array.from(new Uint8Array(digest), value => value.toString(16).padStart(2, '0')).join(''))
  }
  options.signal?.throwIfAborted()
  return hashes
}

/** 用完整清单核验原件，按最新回执补齐缺片，最后仍由原任务统一预检。 */
export async function sendParts(client: ApiClient, root: string, job: UploadJob, file: File, hashes: string[], options: UploadTransferOptions, traceId: string) {
  const { signal } = options
  const post = { method: 'POST', signal, headers: { 'X-Trace-Id': traceId } }
  const progress = await client.request<PartProgress>(root + '/parts', { ...post, body: JSON.stringify({ hashes }) })
  const received = new Set(progress.received)
  let confirmed = 0
  for (const number of received) {
    if (!Number.isInteger(number) || number < 0 || number >= hashes.length) throw new Error('分片编号无效，请刷新任务')
    confirmed += Math.min(partBytes, file.size - number * partBytes)
  }
  if (progress.jobId !== job.id || progress.partBytes !== partBytes || progress.totalBytes !== file.size || confirmed !== progress.receivedBytes || received.size !== progress.received.length)
    throw new Error('分片进度与原文件不一致，请刷新任务')
  /** 当前片在服务端确认后才更新可恢复的字节数。 */
  function checkpoint() {
    options.onPartStage?.('SENDING', confirmed)
    options.onProgress?.(confirmed, file.size)
  }
  checkpoint()
  for (let number = 0; number < hashes.length; number++) {
    if (received.has(number)) continue
    signal?.throwIfAborted()
    const slice = file.slice(number * partBytes, (number + 1) * partBytes)
    const body = new FormData()
    body.append('file', slice, 'part')
    await client.upload<null>(root + '/parts/' + number, body, {
      signal, traceId,
      onProgress: (loaded, total) => {
        if (total > 0) options.onProgress?.(confirmed + Math.floor(slice.size * loaded / total), file.size)
      },
    })
    confirmed += slice.size
    checkpoint()
  }
  signal?.throwIfAborted()
  options.onPartStage?.('MERGING', confirmed)
  return client.request<UploadJob>(root + '/parts/complete', post)
}
