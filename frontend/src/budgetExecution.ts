import { api } from './api'
import { recentDates } from './analysis'
import type { BudgetReport } from './costBudget'

export type Basis = 'estimated' | 'confirmed'
export type Period = 'week' | 'month' | 'current' | 'previous'
export interface ExecutionDates { startDate: string; endDate: string }
export type ExecutionDay = Omit<BudgetReport, 'appId' | 'monitoringEnabled' | 'autoScanEnabled'>
interface Summary {
  comparedDays: number
  budgetCny: string | null
  amountCny: string | null
  usedPercent: string | null
  overBudgetDays: number
  overBudgetCny: string | null
}

export interface ExecutionReport extends ExecutionDates {
  appId: string | null
  enabledDays: number
  plannedCny: string | null
  estimated: Summary
  confirmed: Summary | null
  days: ExecutionDay[]
}

// 近七天和近三十天包含所选日期，本月与上月按上海自然月计算。
export function executionDates(period: Period, anchor: string): ExecutionDates {
  if (period === 'week' || period === 'month') {
    const dates = recentDates(period === 'week' ? 7 : 30, anchor)
    if (dates.startDate < '1970-01-01') dates.startDate = '1970-01-01'
    return dates
  }
  const first = anchor.slice(0, 7) + '-01'
  if (period === 'current') return { startDate: first, endDate: anchor }
  const previous = new Date(first + 'T00:00:00Z')
  previous.setUTCDate(0)
  const endDate = previous.toISOString().slice(0, 10)
  return { startDate: endDate.slice(0, 7) + '-01', endDate }
}

// 日期按包含首尾的自然日校验，阻止未来账期和超长区间。
export function rangeError({ startDate, endDate }: ExecutionDates, today: string) {
  if (![startDate, endDate].every(value => /^\d{4}-\d{2}-\d{2}$/.test(value)
      && Number.isFinite(Date.parse(value)) && new Date(value).toISOString().slice(0, 10) === value)) {
    return '请填写有效的开始和结束日期。'
  }
  if (startDate < '1970-01-01' || endDate > today) return '请选择 1970 年至今天之间的日期。'
  if (startDate > endDate) return '开始日期须早于或等于结束日期。'
  return Date.parse(endDate) - Date.parse(startDate) >= 90 * 86400000 ? '一次最多查询 90 天。' : ''
}

// 按日预算使用的相同应用范围读取整个区间，不逐日发起请求。
export function fetchExecution(dates: ExecutionDates, appId: string, signal: AbortSignal) {
  const params = new URLSearchParams({ ...dates })
  if (appId) params.set('appId', appId)
  return api<ExecutionReport>('/cost-budget/execution?' + params, { signal })
}

// 直接判断十进制余额的符号，刚好用尽的日期不计为超支。
export function overBudget(day: ExecutionDay, basis: Basis) {
  const remaining = day[basis].remainingCny
  return remaining?.startsWith('-') ? remaining.slice(1) : null
}

// 页面和下载文件使用一致的状态名称，区分费用未知、刚好用尽和实际超支。
export function executionState(day: ExecutionDay, basis: Basis) {
  if (!day.budget) return '未设置'
  if (!day.budget.enabled) return '已暂停'
  if (day[basis].amountCny === null) return basis === 'estimated' ? '暂无估算' : '暂无确认'
  if (overBudget(day, basis)) return '已超支'
  if (day[basis].level === 'LIMIT') return '已用尽'
  return day[basis].level === 'WARNING' ? '达到提醒线' : '正常'
}

// 包裹引号并转义应用名称中的公式前缀，金额直接使用未舍入字符串。
function csvField(value: string | number | null | undefined) {
  const raw = String(value ?? '')
  const safe = /^\s*[=+\-@＝＋－＠]/.test(raw) || /^[\r\n\t]/.test(raw) ? "'" + raw : raw
  return '"' + safe.replaceAll('"', '""') + '"'
}

// 按所选费用依据和当前可见行生成带 UTF-8 标记的 CSV，未知金额留空。
export function executionCsv(days: ExecutionDay[], basis: Basis, appId: string, appName: string) {
  const estimated = basis === 'estimated'
  const fields = ['费用日期（上海）', '预算范围', '应用编号', '预算版本', '日预算（元）', '提醒比例（%）',
    estimated ? '估算费用（元）' : '供应商确认费用（元）', '使用率（%）', '超支金额（元）', '状态',
    ...(estimated ? ['已估算笔数', '依据不足笔数', '待核验笔数'] : ['供应商账单版本'])]
  const lines = [fields.map(csvField).join(',')]
  for (const day of days) {
    const usage = day[basis]
    const extra = estimated ? [day.estimatedCount, day.missingCount, day.pendingCount] : [day.billVersion]
    lines.push([day.date, appId ? appName : '共享预算', appId, day.budget?.version, day.budget?.dailyCny,
      day.budget?.warningPercent, usage.amountCny, usage.usedPercent,
      usage.remainingCny === null ? null : overBudget(day, basis) ?? '0', executionState(day, basis), ...extra]
      .map(csvField).join(','))
  }
  return '\uFEFF' + lines.join('\r\n') + '\r\n'
}
