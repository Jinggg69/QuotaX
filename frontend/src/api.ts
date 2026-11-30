export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message)
  }
}

export async function api<T>(path: string, options: RequestInit = {}): Promise<T> {
  const response = await fetch('/admin/v1' + path, options)
  if (!response.ok) {
    const error = await response.json().catch(() => undefined)
    throw new ApiError(response.status, error?.message ?? `请求失败（HTTP ${response.status}）`)
  }
  if (response.status === 204) return undefined as T
  return response.json()
}

export async function change<T>(path: string, method: 'POST' | 'DELETE', body?: object | URLSearchParams) {
  const csrf = await api<{ headerName: string; token: string }>('/session/csrf')
  const headers = new Headers({ [csrf.headerName]: csrf.token })
  if (body && !(body instanceof URLSearchParams)) headers.set('Content-Type', 'application/json')
  return api<T>(path, {
    method,
    headers,
    body: body instanceof URLSearchParams || body === undefined ? body : JSON.stringify(body),
  })
}

export function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : '请求失败'
}
