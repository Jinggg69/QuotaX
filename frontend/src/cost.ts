import { api, change } from './api'
import type { CallStatus } from './billing'

export interface ModelCost {
  requestId: string
  appId: string
  modelName: string
  upstreamModel: string | null
  calledAt: string
  status: CallStatus
  chargedPoints: string | null
  inputTokens: number | null
  outputTokens: number | null
  cacheHit: number | null
  cacheMiss: number | null
  generatedAt: string | null
  priceVersion: string | null
  periodName: 'PEAK' | 'OFF_PEAK' | null
  hitPrice: string | null
  missPrice: string | null
  outputPrice: string | null
  source: string | null
  estimatedCny: string | null
}

export interface ModelPrice {
  modelName: string
  effectiveDate: string
  offHit: string
  offMiss: string
  offOutput: string
  peakHit: string
  peakMiss: string
  peakOutput: string
  source: string
}

export interface CostReport {
  summary: { total: number; estimated: number; missing: number; pending: number; estimatedCny: string | null }
  records: ModelCost[]
  pageSize: number
}

// 金额始终按字符串处理，仅去除小数末尾的零。
export function decimal(value: string | null) {
  return value === null ? '—' : value.includes('.') ? value.replace(/0+$/, '').replace(/\.$/, '') : value
}

// 查询同一上海调用日的汇总及明细。
export function fetchCosts(filters: { date: string; appId: string; modelName: string }, page: number) {
  const params = new URLSearchParams({ ...filters, page: String(page) })
  return api<CostReport>('/model-costs?' + params)
}

// 查询人民币分时价格版本。
export function fetchPrices() {
  return api<ModelPrice[]>('/model-costs/prices')
}

// 发布次日或以后生效的报价。
export function addPrice(price: ModelPrice) {
  return change<void>('/model-costs/prices', 'POST', price)
}
