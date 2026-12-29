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
export type DeliveryFilter = DeliveryStatus | 'OVERDUE' | ''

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

export interface DeliveryDay {
  date: string
  sent: number
  failed: number
  unfinished: number
}

export interface DeliveryMonitor {
  enabled: boolean
  transport: DeliveryPage['transport']
  asOf: string
  pendingGraceSeconds: number
  backlog: { pending: number; processing: number; overdue: number; oldestAt: string | null }
  failures: { code: string; count: number }[]
  trend: DeliveryDay[]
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

// 先汇总消息条数再计算成功率，未完成的消息不参与分母。
export function deliveryTotals(days: DeliveryDay[]) {
  let sent = 0, failed = 0, unfinished = 0
  for (const day of days) {
    sent += day.sent
    failed += day.failed
    unfinished += day.unfinished
  }
  const completed = sent + failed
  let rate = completed ? (sent / completed).toLocaleString('zh-CN', { style: 'percent', maximumFractionDigits: 2 }) : '—'
  if (failed && rate === '100%') rate = '>99.99%'
  if (sent && rate === '0%') rate = '<0.01%'
  return { sent, failed, unfinished, rate }
}

// 以数据库快照时间计算最早未完成消息的等待时长，避免本机时钟偏差。
export function waitingTime(oldestAt: string | null, asOf: string) {
  if (!oldestAt) return '—'
  const seconds = Math.max(0, Math.floor((Date.parse(asOf) - Date.parse(oldestAt)) / 1000))
  if (seconds < 60) return seconds + ' 秒'
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return minutes + ' 分 ' + seconds % 60 + ' 秒'
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return hours + ' 小时 ' + minutes % 60 + ' 分'
  return Math.floor(hours / 24) + ' 天 ' + hours % 24 + ' 小时'
}

// 查询当前应用或全团队的积压、失败原因和所选入队区间的趋势。
export function fetchMonitor(appId: string, days: number, signal: AbortSignal) {
  const query = new URLSearchParams({ days: String(days) })
  if (appId) query.set('appId', appId)
  return api<DeliveryMonitor>('/messages/monitor?' + query, { signal })
}

// 超时可跨多个投递阶段，使用独立的筛选参数。
export function fetchDeliveries(appId: string, status: DeliveryFilter, page: number, signal: AbortSignal) {
  const query = new URLSearchParams({ page: String(page) })
  if (appId) query.set('appId', appId)
  if (status === 'OVERDUE') query.set('overdueOnly', 'true')
  else if (status) query.set('status', status)
  return api<DeliveryPage>('/messages?' + query, { signal })
}

// 仅重试当前看到的失败轮次，服务端返回 204 表示重新入队。
export function retryDelivery(row: Delivery) {
  return change<void>('/messages/' + encodeURIComponent(row.id) + '/retry', 'POST', { retryCount: row.retryCount })
}
