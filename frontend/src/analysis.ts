import { api } from './api'
import { shanghaiToday } from './billing'
import { decimal } from './cost'

export interface AnalysisFilters {
  startDate: string
  endDate: string
  appId: string
  modelName: string
}

export interface CostMetrics {
  total: number
  estimated: number
  missing: number
  pending: number
  estimatedCny: string | null
  chargedPoints: string
  inputTokens: string
  outputTokens: string
  cacheHitTokens: string
  cacheInputTokens: string
  cacheHitPercent: string | null
}

export interface CostDay {
  date: string
  metrics: CostMetrics
}

export interface CostShare {
  key: string
  estimated: number
  estimatedCny: string
  sharePercent: string | null
}

export interface CostAnalysis {
  summary: CostMetrics
  trend: CostDay[]
  applications: CostShare[]
  models: CostShare[]
}

// 按上海今天推算包含首尾两日的快捷区间，避免浏览器本地时区影响日期。
export function recentDates(days: number) {
  const endDate = shanghaiToday()
  const start = new Date(endDate + 'T00:00:00Z')
  start.setUTCDate(start.getUTCDate() - days + 1)
  return { startDate: start.toISOString().slice(0, 10), endDate }
}

// 按原始十进制字符串展示费用，不将未知费用显示为零。
export function yuan(amount: string | null) {
  return amount === null ? '—' : '¥' + decimal(amount)
}

// 保留服务端返回的百分数精度，分母无效时留空。
export function percent(value: string | null) {
  return value === null ? '—' : value + '%'
}

// 请求一个筛选范围的全部统计，允许切换条件或离开页面时取消。
export function fetchAnalysis(filters: AnalysisFilters, signal: AbortSignal) {
  return api<CostAnalysis>('/model-costs/analysis?' + new URLSearchParams({ ...filters }), { signal })
}

// 将十进制字符串对齐到同一小数位后再以整数计算环比，避免丢失小额费用。
export function relativeChange(amount: string | null, previous: string | null) {
  if (amount === null || previous === null) return '—'
  const [whole, part = ''] = amount.split('.')
  const [oldWhole, oldPart = ''] = previous.split('.')
  const scale = Math.max(part.length, oldPart.length)
  const now = BigInt(whole + part.padEnd(scale, '0'))
  const before = BigInt(oldWhole + oldPart.padEnd(scale, '0'))
  if (before === 0n) return '—'
  const difference = now - before
  const absolute = difference < 0n ? -difference : difference
  const tenths = (absolute * 1000n + before / 2n) / before
  if (tenths === 0n) return difference === 0n ? '持平' : (difference > 0n ? '涨幅' : '降幅') + '不足 0.1%'
  return (difference > 0n ? '+' : '−') + tenths / 10n + '.' + tenths % 10n + '%'
}

// 命中率采用百分点差，避免把百分数之差误读成增幅。
export function rateChange(rate: string | null, previous: string | null) {
  if (rate === null || previous === null) return '—'
  const diff = (Math.round(Number(rate) * 100) - Math.round(Number(previous) * 100)) / 100
  return diff === 0 ? '持平' : (diff > 0 ? '+' : '−') + Math.abs(diff).toFixed(2) + ' 个百分点'
}
