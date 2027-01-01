import type { UploadJob } from '../types/api'

/** 统一显示本地文件、服务器传输结果和空间策略中的字节数。 */
export function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 ** 2) return `${(bytes / 1024).toFixed(1)} KB`
  if (bytes < 1024 ** 3) return `${(bytes / 1024 ** 2).toFixed(1)} MB`
  return `${(bytes / 1024 ** 3).toFixed(1)} GB`
}

/** 扩展名只用于本地提示，不替代服务器的内容识别与安全检查。 */
export function fileExtension(name: string) {
  const dot = name.lastIndexOf('.')
  return dot > 0 ? name.slice(dot + 1).toLowerCase() : ''
}

/** 单个传输尝试的本地状态，完成只表示传输及预检通过。 */
export interface LocalUpload {
  /** 原文件只在当前页面内持有。 */
  file: File
  /** 服务端任务标识，准备结果未知时为空。 */
  jobId: string
  /** 原准备请求未取得回执时重用，避免创建重复任务。 */
  prepareKey: string
  /** 刷新后复用任务，选择原文件只恢复预检。 */
  resumeJob?: UploadJob
  /** 当前分片阶段，只有传输中可主动暂停。 */
  partStage?: 'HASHING' | 'SENDING' | 'MERGING'
  /** 服务端已确认的分片字节数，暂停时忽略在途字节。 */
  received?: number
  /** 本地排队、传输或结束状态。 */
  state: 'QUEUED' | 'UPLOADING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'
  /** XHR 已传输的请求字节数，包含 multipart 边界。 */
  loaded: number
  /** 浏览器报告的请求总字节，未知时为零。 */
  total: number
  /** 单项错误独立保留，其他文件可以继续传输。 */
  error: string
  /** 失败源于传输异常时允许用户主动核对后重试。 */
  interrupted: boolean
  /** 替换失败任务时记录来源，准备请求重试仍保留原关联。 */
  retryOf?: string
  /** 预检完成后正在登记草稿，不能再取消已上传的文件。 */
  registering?: boolean
}

/** 每次独立提交只生成一个任务准备键。 */
export function queuedUpload(file: File, retryOf?: string): LocalUpload {
  return { file, retryOf, jobId: '', prepareKey: crypto.randomUUID(), state: 'QUEUED', loaded: 0, total: 0, error: '', interrupted: false }
}
