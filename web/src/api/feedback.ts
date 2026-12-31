import { ApiError } from './client'

/** 保留业务拒绝原因并补充恢复方向；提示不会触发自动写入或把所有冲突视为版本过期。 */
export function errorMessageOf(cause: unknown, fallback = '操作失败，请稍后重试'): string {
  if (cause instanceof ApiError) {
    const guidance = cause.status === 409
      ? '请重新读取当前状态，核对冲突原因后再决定是否提交。'
      : cause.status === 403 || cause.status === 404
        ? '可返回首页或切换工作空间。如需访问，请联系空间管理员核对权限与对象状态。'
        : cause.status === 401
          ? '请重新登录后继续。'
          : cause.status === 0
            ? '请检查网络，再重新读取状态；已提交操作可能处于结果未知状态，请先核对。'
            : ''
    const references = [
      cause.requestId !== 'unknown' && cause.requestId ? `请求 ID：${cause.requestId}` : '',
      cause.traceId !== 'unknown' && cause.traceId && cause.traceId !== cause.requestId ? `链路 ID：${cause.traceId}` : '',
    ].filter(Boolean)
    return [cause.message || fallback, guidance, ...references].filter(Boolean).join(' ')
  }
  if (cause instanceof TypeError) return '无法连接服务，请检查网络后重新读取状态；已提交操作可能处于结果未知状态，请先核对。'
  return cause instanceof Error ? cause.message : fallback
}
