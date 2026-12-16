import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosHeaders } from 'axios'
import { ElMessage } from 'element-plus'

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() }
}))

import { AppError } from './errors'

const tokenGetter = vi.fn<() => string | null>()
const operatorResolver = vi.fn<() => string>()
const authCleaner = vi.fn()
// routerGetter mock 用 unknown 类型, 在 setRouterGetter 调用处强转为生产函数签名.
const routerGetter = vi.fn<() => unknown>()
type RouterLike = Parameters<typeof setRouterGetter>[0]
function setRouterLike(fn: RouterLike) {
  setRouterGetter(fn)
}

vi.mock('@/api/auth', () => ({}))

import {
  _test,
  setAuthTokenGetter,
  setOperatorResolver,
  setAuthCleaner,
  setRouterGetter
} from './request'

beforeEach(() => {
  tokenGetter.mockReset()
  operatorResolver.mockReset()
  authCleaner.mockReset()
  routerGetter.mockReset()
  setAuthTokenGetter(tokenGetter)
  setOperatorResolver(operatorResolver)
  setAuthCleaner(authCleaner)
  setRouterLike(routerGetter as unknown as RouterLike)
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('request interceptor — Authorization + X-Operator injection', () => {
  it('injects Authorization: Bearer <token> when token getter returns a value', () => {
    tokenGetter.mockReturnValue('tok-abc')
    operatorResolver.mockReturnValue('alice')
    const config = { headers: new AxiosHeaders() }
    const out = _test.onRequestFulfilled(config as never)
    expect(out.headers.get('Authorization')).toBe('Bearer tok-abc')
    expect(out.headers.get('X-Operator')).toBe('alice')
  })

  it('skips Authorization when token is null but still sets X-Operator', () => {
    tokenGetter.mockReturnValue(null)
    operatorResolver.mockReturnValue('system')
    const config = { headers: new AxiosHeaders() }
    const out = _test.onRequestFulfilled(config as never)
    expect(out.headers.get('Authorization')).toBeUndefined()
    expect(out.headers.get('X-Operator')).toBe('system')
  })

  it('reads token + operator fresh on every request (no stale closure)', () => {
    tokenGetter.mockReturnValueOnce('tok-1').mockReturnValueOnce('tok-2')
    operatorResolver.mockReturnValue('bob')
    const out1 = _test.onRequestFulfilled({ headers: new AxiosHeaders() } as never)
    const out2 = _test.onRequestFulfilled({ headers: new AxiosHeaders() } as never)
    expect(out1.headers.get('Authorization')).toBe('Bearer tok-1')
    expect(out2.headers.get('Authorization')).toBe('Bearer tok-2')
  })
})

describe('response interceptor — 401 全局处理', () => {
  it('triggers authCleaner + router.replace(/login?next=) when 401 on a protected path', async () => {
    const replace = vi.fn()
    routerGetter.mockReturnValue({
      currentRoute: { value: { fullPath: '/admin/users?x=1', path: '/admin/users' } },
      replace
    })
    const err = {
      response: { status: 401, data: { message: 'token expired' } },
      message: 'Request failed'
    }
    await expect(_test.onResponseRejected(err)).rejects.toBeInstanceOf(Error)
    expect(authCleaner).toHaveBeenCalledTimes(1)
    expect(replace).toHaveBeenCalledWith({ path: '/login', query: { next: '/admin/users?x=1' } })
  })

  it('still triggers authCleaner but skips replace when 401 happens on /login itself', async () => {
    const replace = vi.fn()
    routerGetter.mockReturnValue({
      currentRoute: { value: { fullPath: '/login?next=/x', path: '/login' } },
      replace
    })
    await expect(
      _test.onResponseRejected({ response: { status: 401, data: {} } })
    ).rejects.toBeDefined()
    expect(authCleaner).toHaveBeenCalledTimes(1)
    expect(replace).not.toHaveBeenCalled()
  })

  it('still triggers authCleaner but skips replace when 401 happens on /register', async () => {
    const replace = vi.fn()
    routerGetter.mockReturnValue({
      currentRoute: { value: { fullPath: '/register', path: '/register' } },
      replace
    })
    await expect(
      _test.onResponseRejected({ response: { status: 401, data: {} } })
    ).rejects.toBeDefined()
    expect(authCleaner).toHaveBeenCalledTimes(1)
    expect(replace).not.toHaveBeenCalled()
  })

  it('does NOT call authCleaner for non-401 errors (e.g. 500, 403)', async () => {
    routerGetter.mockReturnValue({
      currentRoute: { value: { fullPath: '/host/list', path: '/host/list' } },
      replace: vi.fn()
    })
    await expect(
      _test.onResponseRejected({ response: { status: 500, data: {} } })
    ).rejects.toBeDefined()
    expect(authCleaner).not.toHaveBeenCalled()
    await expect(
      _test.onResponseRejected({ response: { status: 403, data: {} } })
    ).rejects.toBeDefined()
    expect(authCleaner).not.toHaveBeenCalled()
  })

  it('still rejects the original error after handling 401 (downstream catch sees the rejection)', async () => {
    routerGetter.mockReturnValue({
      currentRoute: { value: { fullPath: '/x', path: '/x' } },
      replace: vi.fn()
    })
    await expect(
      _test.onResponseRejected({ response: { status: 401, data: {} } })
    ).rejects.toBeInstanceOf(Error)
  })
})

describe('response interceptor — 非 401 HTTP / 网络错误兜底', () => {
  it('wraps 4xx with backend code into AppError carrying the business code', async () => {
    routerGetter.mockReturnValue(null)
    const err = {
      response: { status: 400, data: { code: 40011, message: '密码太弱' } }
    }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({
      code: 40011,
      status: 400,
      message: '密码太弱'
    })
  })

  it('wraps pure network error into AppError with friendly Chinese message', async () => {
    routerGetter.mockReturnValue(null)
    const err = { message: 'Network Error' }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({
      code: undefined,
      message: '网络连接异常, 请检查网络后重试'
    })
  })

  it('maps client timeout to a distinct friendly message', async () => {
    routerGetter.mockReturnValue(null)
    const err = { message: 'timeout of 30000ms exceeded' }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({
      code: undefined,
      message: '请求超时, 请稍后重试'
    })
  })

  it('summarizes HTTP error with non-Result body by status (no raw English/page text)', async () => {
    routerGetter.mockReturnValue(null)
    const err = {
      response: { status: 502, data: '<html>Bad Gateway</html>' },
      message: 'Request failed with status code 502'
    }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({
      code: undefined,
      message: '请求失败 (HTTP 502)'
    })
  })
})

describe('response interceptor — 403 喊出 无权限提示 (v3: 不让越权操作静默失败)', () => {
  afterEach(() => {
    vi.mocked(ElMessage.error).mockClear()
  })

  it('业务码 10003 → 默认 ElMessage.error 后端文案', async () => {
    const doCall = () =>
      Promise.resolve().then(() =>
        _test.onResponseFulfilled({
          data: {
            code: 10003,
            message: '当前角色暂未包含此功能, 如需使用请联系管理员开通',
            data: null
          },
          config: {}
        } as never)
      )
    await expect(doCall()).rejects.toThrow(AppError)
    await expect(doCall()).rejects.toMatchObject({
      code: 10003,
      message: '当前角色暂未包含此功能, 如需使用请联系管理员开通'
    })
    expect(ElMessage.error).toHaveBeenCalledWith('当前角色暂未包含此功能, 如需使用请联系管理员开通')
  })

  it('业务码 10003 + suppressForbiddenToast → 安静 reject', async () => {
    await expect(
      Promise.resolve().then(() =>
        _test.onResponseFulfilled({
          data: { code: 10003, message: '当前角色暂未包含此功能, 如需使用请联系管理员开通', data: null },
          config: { suppressForbiddenToast: true }
        } as never)
      )
    ).rejects.toMatchObject({ code: 10003 })
    expect(ElMessage.error).not.toHaveBeenCalled()
  })

  it('HTTP 403 → 优先后端 message; roles 空数组文案原样透出', async () => {
    const err = {
      config: {},
      response: {
        status: 403,
        data: { code: 10003, message: '您当前未绑定任何角色, 请联系管理员审批/分配角色后重试', data: { roles: [] } }
      }
    }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({ code: 10003, status: 403 })
    expect(ElMessage.error).toHaveBeenCalledWith('您当前未绑定任何角色, 请联系管理员审批/分配角色后重试')
  })

  it('后端无文案 → fallback「暂时无法访问此功能，如需使用请联系管理员」', async () => {
    const err = { config: {}, response: { status: 403, data: {} } }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({ status: 403 })
    expect(ElMessage.error).toHaveBeenCalledWith('暂时无法访问此功能，如需使用请联系管理员')
  })

  it('suppressForbiddenToast 配置 → 安静拒绝 (silent / 探测型调用逃生门)', async () => {
    const err = {
      config: { suppressForbiddenToast: true },
      response: { status: 403, data: { code: 10003, message: '当前角色暂未包含此功能, 如需使用请联系管理员开通' } }
    }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({ code: 10003 })
    expect(ElMessage.error).not.toHaveBeenCalled()
  })

  it('非 403 业务错误 → 不触发该 toast (走调用方 useErrorHandler)', async () => {
    await expect(
      Promise.resolve().then(() =>
        _test.onResponseFulfilled({
          data: { code: 43004, message: '草稿不存在', data: null },
          config: {}
        } as never)
      )
    ).rejects.toMatchObject({ code: 43004 })
    expect(ElMessage.error).not.toHaveBeenCalled()
  })

  it('HTTP 401 → 不触发 403 toast', async () => {
    routerGetter.mockReturnValue(null)
    const err = { config: {}, response: { status: 401, data: { message: '请先登录' } } }
    await expect(_test.onResponseRejected(err)).rejects.toMatchObject({ status: 401 })
    expect(ElMessage.error).not.toHaveBeenCalled()
  })
})