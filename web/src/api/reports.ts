import type { ApiClient } from './client'
import type { PageResult } from '../types/api'
import type { ReportEntry, ReportFeedback, ReportFormat, ReportJob, ReportOption, ReportParameters, ReportShare, ReportView } from '../types/reports'

/** 每个实例只操作一个空间，确认、导出和分享命令复用网络重试键。 */
export function reportApi(client: ApiClient, workspaceId: string) {
  const root = '/workspaces/' + workspaceId
  /** 当前身份的版本和分享始终回源鉴权。 */
  function get<T>(path: string) { return client.request<T>(root + path, { cache: 'no-store' }) }
  /** 命令成功回执仅对支持幂等键的操作生效。 */
  function post<T>(path: string, body: object, key?: string) {
    const options = { method: 'POST', body: JSON.stringify(body) }
    return key ? client.command<T>(root + path, options, key) : client.request<T>(root + path, options)
  }
  return {
    /** 可用模板及附加权限。 */
    templates: () => get<ReportOption[]>('/report-templates'),
    /** 预览不会发起生成。 */
    preview: (parameters: ReportParameters, reportId?: string) => post<ReportView>('/reports/preview', { parameters, reportId }),
    /** 服务端确认令牌与预览内容绑定。 */
    confirm: (token: string, key: string, reportId?: string) => post<ReportJob>(reportId ? '/reports/' + reportId + '/regenerate' : '/reports', { token }, key),
    /** 我的报告或一份报告的全部版本。 */
    directory: (page: number, reportId?: string) => get<PageResult<ReportEntry>>('/reports' + (reportId ? '/' + reportId + '/versions' : '') + '?size=10&page=' + page),
    /** 本人版本。 */
    version: (id: string) => get<ReportView>('/report-versions/' + id),
    /** 提交异步导出。 */
    export: (id: string, format: ReportFormat, key: string) => post<ReportJob>('/report-versions/' + id + '/exports', { format }, key),
    /** 取回已完成文件。 */
    download: (id: string) => client.download(root + '/exports/' + id + '/content'),
    /** 查询本人的异步作业。 */
    job: (id: string) => get<ReportJob>('/jobs/' + id),
    /** 失败重试沿用原始版本。 */
    retry: (id: string) => post<ReportJob>('/jobs/' + id + '/retry', {}),
    /** 仅限单个收件人。 */
    send: (id: string, username: string, expiresAt: string, key: string) => post<ReportShare>('/report-versions/' + id + '/shares', { username, expiresAt }, key),
    /** 本人收到的授权或本人版本的分享记录。 */
    shares: (page: number, version?: string) => get<PageResult<ReportShare>>((version ? '/report-versions/' + version + '/shares' : '/report-shares') + '?size=10&page=' + page),
    /** 每次从收件箱打开都核对双方范围。 */
    shared: (id: string) => get<ReportView>('/report-shares/' + id),
    /** 撤销本版本授权。 */
    revoke: (id: string) => client.request<string>(root + '/report-shares/' + id, { method: 'DELETE' }),
    /** 分享内的反馈处理。 */
    feedback: (id: string, feedback: ReportFeedback) => post<ReportShare>('/report-shares/' + id + '/feedback', { feedback }),
  }
}
