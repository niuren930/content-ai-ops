import { describe, expect, it } from 'vitest'
import { ApiError } from './client'
import { errorMessageOf } from './feedback'

describe('请求失败恢复提示', () => {
  it('保留业务冲突原因和追踪标识，要求核对而非承诺刷新可以消除冲突', () => {
    const message = errorMessageOf(new ApiError('同一幂等键不能使用不同参数', 409, 'IDEMPOTENCY_CONFLICT', 'request-a', 'trace-a'))
    expect(message).toContain('同一幂等键不能使用不同参数')
    expect(message).toContain('核对冲突原因')
    expect(message).toContain('请求 ID：request-a')
    expect(message).toContain('链路 ID：trace-a')
  })

  it.each([403, 404])('为拒绝访问 %s 提供安全出口且不推断对象存在', status => {
    const message = errorMessageOf(new ApiError('无法访问', status, 'DENIED', 'unknown'))
    expect(message).toContain('返回概览或切换工作空间')
    expect(message).not.toContain('unknown')
    expect(message).not.toContain('对象存在')
  })

  it('将网络错误转成中文并说明结果未知，未知异常仍使用调用方兜底', () => {
    expect(errorMessageOf(new TypeError('Failed to fetch'))).toContain('结果未知')
    expect(errorMessageOf(new TypeError('Failed to fetch'))).not.toContain('Failed to fetch')
    expect(errorMessageOf(null, '无法加载列表')).toBe('无法加载列表')
    expect(errorMessageOf(new Error('请输入标题'))).toBe('请输入标题')
  })
})
