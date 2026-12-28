import { ref } from 'vue'
import { api, change } from './api'
import { decimal } from './cost'

type Level = 'WARNING' | 'LIMIT'

export interface BudgetSettings {
  version: number
  dailyCny: string
  warningPercent: number
  enabled: boolean
}

export interface BudgetUsage {
  amountCny: string | null
  usedPercent: string | null
  remainingCny: string | null
  level: Level | null
}

export interface BudgetReport {
  date: string
  appId: string | null
  budget: (BudgetSettings & { effectiveDay: string; operatorName: string; updatedAt: string }) | null
  estimated: BudgetUsage
  confirmed: BudgetUsage
  estimatedCount: number
  missingCount: number
  pendingCount: number
  billVersion: number | null
  monitoringEnabled: boolean
  autoScanEnabled: boolean
}

export interface BudgetChange {
  budget: NonNullable<BudgetReport['budget']>
  previousDailyCny: string | null
  previousWarningPercent: number | null
  previousEnabled: boolean | null
}

export interface BudgetHistory {
  records: BudgetChange[]
  nextVersion: number | null
}

export interface BudgetAlert {
  id: string
  appId: string | null
  appName: string | null
  date: string
  budgetVersion: number
  basis: 'ESTIMATED' | 'CONFIRMED'
  level: Level
  thresholdPercent: number
  dailyCny: string
  amountCny: string
  billVersion: number | null
  triggeredAt: string
  acknowledgedBy: string | null
  acknowledgedAt: string | null
  resolvedBy: string | null
  resolvedAt: string | null
}

export interface AlertSource {
  key: string | null
  displayName: string | null
  calls: number | null
  amountCny: string
  sharePercent: string
}

export interface AlertDetail {
  alert: BudgetAlert
  thresholdCny: string
  overBudgetCny: string
  resolutionNote: string | null
  applications: AlertSource[]
  models: AlertSource[]
}

export type AlertFilter = 'all' | 'unread' | 'unresolved'

export interface AlertPage {
  page: number
  pageSize: number
  total: number
  unread: number
  globalUnread: number
  unresolved: number
  records: BudgetAlert[]
}

const path = '/cost-budget'
export const unreadBudgetAlerts = ref<number>()
let revision = 0

// 金额全程保留十进制字符串，不允许零、负数或超出数据库精度的预算。
export function validBudget(value: string, percent: number) {
  return /^(0|[1-9]\d{0,25})(\.\d{1,12})?$/.test(value) && /[1-9]/.test(value)
    && Number.isInteger(percent) && percent > 0 && percent < 100
}

// 用整数计算预警线的实际金额，避免浮点误差或提前舍入小额阈值。
export function warningAmount(value: string, percent: number) {
  if (!validBudget(value, percent)) return null
  const [whole, fraction = ''] = value.split('.')
  const scale = fraction.length + 2
  const digits = (BigInt(whole + fraction) * BigInt(percent)).toString().padStart(scale + 1, '0')
  return decimal(digits.slice(0, -scale) + '.' + digits.slice(-scale))
}

// 仅对进度条宽度截断，文字仍显示服务端返回的超额比例。
export function progressWidth(percent: string | null) {
  return Math.min(100, Math.max(0, Number(percent) || 0)) + '%'
}

// 统一编码预算范围，省略应用编号表示共享预算。
function budgetQuery(appId?: string | null, params: Record<string, string> = {}) {
  const query = new URLSearchParams(params)
  if (appId) query.set('appId', appId)
  return query.size ? '?' + query : ''
}

// 按上海调用日及预算范围读取报表或触发手动检查。
export function fetchBudget(date: string, check = false, signal?: AbortSignal, appId?: string) {
  const query = budgetQuery(appId, date ? { date } : {})
  return check ? change<BudgetReport>(path + '/check' + query, 'POST', undefined, signal)
    : api<BudgetReport>(path + query, { signal })
}

// 以打开设置时的范围和版本提交当天配置。
export function saveBudget(settings: BudgetSettings, appId?: string | null) {
  return change<BudgetReport>(path + budgetQuery(appId), 'POST', settings)
}

// 在同一范围按版本号向前查询，避免其他运营保存配置后翻页重复。
export function fetchBudgetHistory(throughVersion: number | undefined, signal: AbortSignal, appId?: string | null) {
  const query = budgetQuery(appId, throughVersion === undefined ? {} : { throughVersion: String(throughVersion) })
  return api<BudgetHistory>(path + '/history' + query, { signal })
}

// 按应用、阅读与处理状态筛选，未指定应用时查看全团队预警。
export function fetchAlerts(filter: AlertFilter, page: number, signal: AbortSignal, appId?: string) {
  const query = budgetQuery(appId, {
    unreadOnly: String(filter === 'unread'), unresolvedOnly: String(filter === 'unresolved'), page: String(page),
  })
  return api<AlertPage>(path + '/alerts' + query, { signal })
}

// 查询触发时的预算、费用来源及不可覆盖的处置说明。
export function fetchAlertDetail(id: string, signal: AbortSignal) {
  return api<AlertDetail>(path + '/alerts/' + encodeURIComponent(id), { signal })
}

// 提交明确的处理结果，操作人由服务端从当前会话获取。
export function resolveAlert(id: string, note: string) {
  return change<AlertDetail>(path + '/alerts/' + encodeURIComponent(id) + '/resolve', 'POST', { note: note.trim() })
}

// 标记一条站内通知已读，不改变预算及调用状态。
export function acknowledgeAlert(id: string) {
  return change<void>(path + '/alerts/' + encodeURIComponent(id) + '/ack', 'POST')
}

// 刷新后使先前的未读数请求失效，退出时清空导航。
export function setUnreadBudgetAlerts(count?: number) {
  revision++
  unreadBudgetAlerts.value = count
}

// 导航仅查询数量，网络失败保留上次成功的数据。
export async function refreshBudgetAlerts() {
  const current = ++revision
  try {
    const count = await api<number>(path + '/alerts/unread-count')
    if (revision === current) unreadBudgetAlerts.value = count
  } catch { /* 下次轮询重试 */ }
}
