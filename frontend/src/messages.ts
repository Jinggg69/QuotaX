import { api, change } from './api'
import type { BudgetAlert } from './costBudget'

export const deliveryStates = {
  FAILED: '投递失败',
  PENDING: '等待投递',
  PUBLISHING: '正在派发',
  PUBLISHED: '等待消费',
  SENDING: '发送中',
  SENT: '已送达',
}
export type DeliveryStatus = keyof typeof deliveryStates

export interface Delivery extends Pick<BudgetAlert, 'id' | 'appId' | 'appName' | 'date' | 'basis' | 'level' | 'thresholdPercent'> {
  event: 'COST_ALERT'
  status: DeliveryStatus
  attempts: number
  lastError: string | null
  nextAttemptAt: string | null
  retryCount: number
  retriedBy: string | null
  retriedAt: string | null
  createdAt: string
  updatedAt: string
}

export interface DeliveryPage {
  enabled: boolean
  transport: 'local' | 'rocketmq' | null
  maxAttempts: number
  total: number
  failed: number
  page: number
  pageSize: number
  records: Delivery[]
}

const reasons: Record<string, string> = {
  PUBLISH_ERROR: '队列发布失败',
  LEASE_EXPIRED: '投递未确认',
  TIMEOUT: '接收端超时',
  NETWORK: '网络连接失败',
  SEND_ERROR: '发送异常',
  MISSING_EVENT: '缺少预警记录',
}

// 只展示已知错误码或 HTTP 状态，不显示接收端返回的原始信息。
export function deliveryError(code: string) {
  if (/^HTTP_\d{3}$/.test(code)) return '接收端返回 HTTP ' + code.slice(5)
  return Object.hasOwn(reasons, code) ? reasons[code] : '投递异常'
}

// 省略范围时查看全团队，保留当前应用和选中的投递状态。
export function fetchDeliveries(appId: string, status: DeliveryStatus | '', page: number, signal: AbortSignal) {
  const query = new URLSearchParams({ page: String(page) })
  if (appId) query.set('appId', appId)
  if (status) query.set('status', status)
  return api<DeliveryPage>('/messages?' + query, { signal })
}

// 仅重试当前看到的失败轮次，服务端返回 204 表示重新入队。
export function retryDelivery(row: Delivery) {
  return change<void>('/messages/' + encodeURIComponent(row.id) + '/retry', 'POST', { retryCount: row.retryCount })
}
