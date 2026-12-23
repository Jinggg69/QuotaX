import { api, change } from './api'
import type { ModelCost } from './cost'

export type CallStatus = 'RESERVED' | 'IN_FLIGHT' | 'PENDING_REVIEW' | 'SETTLED' | 'RELEASED'

export interface CallRecord {
  requestId: string
  idempotencyKey: string
  status: CallStatus
  reservedPoints: string
  chargedPoints: string | null
  inputTokens: number | null
  outputTokens: number | null
  settlementLedgerId: string | null
  result: string | null
  reason: string | null
}

export interface UsageRecord {
  appId: string
  routeCode: string
  providerType: string
  modelName: string | null
  upstreamResponseId: string | null
  upstreamModel: string | null
  finishReason: string | null
  latencyMs: number | null
  calledAt: string
  call: CallRecord
  cost: ModelCost | null
}

export interface AppTotal {
  appId: string
  count: number
  inputTokens: number
  outputTokens: number
  chargedPoints: string
}

export interface Bill {
  bookDay: string
  status: string
  chargedPoints: string
  applications: AppTotal[]
}

export interface BillLine {
  appId: string
  requestId: string
  callLedgerId: string
  providerReceiptId: string | null
  calledAt: string
  chargedPoints: string
}

const shanghaiTimeFormat = new Intl.DateTimeFormat('zh-CN', {
  dateStyle: 'medium',
  timeStyle: 'medium',
  timeZone: 'Asia/Shanghai',
  hourCycle: 'h23',
})

const shanghaiDayFormat = new Intl.DateTimeFormat('en-CA', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  timeZone: 'Asia/Shanghai',
})

const routeLabels = new Map([
  ['summary', '摘要（按 Token）'],
  ['classify', '分类（按次）'],
])

const callStatusLabels = new Map<string, string>([
  ['RESERVED', '已预占'],
  ['IN_FLIGHT', '处理中'],
  ['PENDING_REVIEW', '待核验'],
  ['SETTLED', '已结算'],
  ['RELEASED', '已释放'],
])

const statementStatusLabels = new Map([
  ['PREVIEW', '今日预览'],
  ['DRAFT', '草稿'],
  ['PUBLISHED', '已发布'],
])

export const callStatusOptions: { value: CallStatus; label: string }[] = [
  { value: 'SETTLED', label: '已结算' },
  { value: 'PENDING_REVIEW', label: '待核验' },
  { value: 'RELEASED', label: '已释放' },
  { value: 'IN_FLIGHT', label: '处理中' },
  { value: 'RESERVED', label: '已预占' },
]

// 按应用、上海时间调用发起日和状态筛选调用用量。
export function fetchUsage(appId = '', date = '', status = '') {
  const params = new URLSearchParams()
  if (appId) params.set('appId', appId)
  if (date) params.set('date', date)
  if (status) params.set('status', status)
  return api<UsageRecord[]>('/usage' + (params.size ? '?' + params : ''))
}

// 获取今天（上海时间）的实时账单预览。
export function fetchPreview() {
  return api<Bill>('/statements/preview')
}

// 获取已生成的日账单列表（含草稿与已发布）。
export function fetchStatements() {
  return api<Bill[]>('/statements')
}

// 获取指定入账日的账单明细及关联凭证编号。
export function fetchStatementLines(bookDay: string) {
  return api<BillLine[]>(`/statements/${encodeURIComponent(bookDay)}/lines`)
}

// 为指定已结束入账日手动生成或复用日账单。
export function generateStatement(bookDay: string) {
  return change<Bill>(`/statements/${encodeURIComponent(bookDay)}/generate`, 'POST')
}

// 将 ISO 时间戳格式化为上海时区的日期时间文本。
export function formatShanghaiTime(value: string) {
  return shanghaiTimeFormat.format(new Date(value))
}

// 获取上海当前日期作为成本查询默认值。
export function shanghaiToday() {
  return shanghaiDayFormat.format(new Date())
}

// 计算上海时区昨天的 YYYY-MM-DD 日期字符串，用作手动出账默认日期。
export function shanghaiYesterday() {
  const today = shanghaiDayFormat.format(new Date())
  const date = new Date(`${today}T00:00:00+08:00`)
  date.setUTCDate(date.getUTCDate() - 1)
  return shanghaiDayFormat.format(date)
}

// 返回路由码对应的中文名称与计价方式说明。
export function routeLabel(routeCode: string) {
  return routeLabels.get(routeCode) ?? routeCode
}

// 返回调用状态对应的中文标签。
export function callStatusLabel(status: string) {
  return callStatusLabels.get(status) ?? status
}

// 返回账单状态对应的中文标签。
export function statementStatusLabel(status: string) {
  return statementStatusLabels.get(status) ?? status
}

// 累加账单内各应用的调用笔数。
export function sumBillCalls(bill: Bill) {
  return bill.applications.reduce((sum, item) => sum + item.count, 0)
}

const shortShanghai = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', month: '2-digit', day: '2-digit', hour: '2-digit',
  minute: '2-digit', second: '2-digit', hourCycle: 'h23',
})

// 表格中将上海时间压缩为单行，完整时间保留在详情和悬浮提示中。
export function shortTime(value: string) {
  return shortShanghai.format(new Date(value))
}

// 在用量列表、工作台和演示回执中统一显示调用状态。
export function callBadgeClass(status: string) {
  if (status === 'SETTLED') return 'badge badge-success'
  if (status === 'PENDING_REVIEW') return 'badge badge-warning'
  return 'badge badge-neutral'
}
