export class ApiError extends Error {
  // 将 HTTP 状态码和错误消息保存在同一个错误对象中。
  constructor(readonly status: number, message: string) {
    super(message)
  }
}

// 调用运营接口并解析响应，将失败状态转换成统一异常。
export async function api<T>(path: string, options: RequestInit = {}): Promise<T> {
  const response = await fetch('/admin/v1' + path, options)
  if (!response.ok) {
    const error = await response.json().catch(() => undefined)
    throw new ApiError(response.status, error?.message ?? `请求失败（HTTP ${response.status}）`)
  }
  if (response.status === 204) return undefined as T
  return response.json()
}

// 取得 CSRF 令牌后提交运营请求，允许调用方同时取消令牌获取和业务请求。
export async function change<T>(path: string, method: 'POST' | 'DELETE', body?: object | URLSearchParams, signal?: AbortSignal) {
  const csrf = await api<{ headerName: string; token: string }>('/session/csrf', { signal })
  const headers = new Headers({ [csrf.headerName]: csrf.token })
  if (body && !(body instanceof URLSearchParams)) headers.set('Content-Type', 'application/json')
  return api<T>(path, {
    method,
    signal,
    headers,
    body: body instanceof URLSearchParams || body === undefined ? body : JSON.stringify(body),
  })
}

// 提取用于页面提示的错误消息。
export function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : '请求失败'
}
