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
