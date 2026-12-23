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

// 按字符串四舍五入格式化人民币金额，正数低于最小显示单位时标示为小于该单位。
export function money(value: string | null, digits = 2) {
  if (value === null) return '—'
  const trimmed = value.trim()
  const negative = trimmed.startsWith('-')
  const unsigned = negative ? trimmed.slice(1) : trimmed
  const [rawWhole = '0', rawFrac = ''] = unsigned.split('.')
  const wholeDigits = rawWhole.replace(/^0+(?=\d)/, '') || '0'
  const scale = Math.max(0, digits)
  const fracDigits = rawFrac.replace(/[^0-9]/g, '')
  const exact = BigInt(wholeDigits + fracDigits)
  if (exact === 0n) return '¥' + (scale ? '0.' + '0'.repeat(scale) : '0')
  const unit = scale ? '0.' + '0'.repeat(scale - 1) + '1' : '1'
  const thresholdShift = Math.max(0, fracDigits.length - scale)
  const scaledThreshold = 10n ** BigInt(thresholdShift)
  const wholeInt = BigInt(wholeDigits)
  const fracInt = fracDigits ? BigInt(fracDigits) : 0n
  if (!negative && wholeInt === 0n && fracDigits.length >= scale && fracInt < scaledThreshold) {
    return `<¥${unit}`
  }
  const padded = fracDigits.padEnd(scale + 1, '0')
  const keep = padded.slice(0, scale)
  const roundUp = Number(padded[scale] ?? '0') >= 5
  const total = BigInt(wholeDigits + keep) + (roundUp ? 1n : 0n)
  const str = total.toString().padStart(scale + 1, '0')
  const intPart = scale ? str.slice(0, -scale) : str
  const decPart = scale ? '.' + str.slice(-scale) : ''
  return `${negative ? '−' : ''}¥${intPart}${decPart}`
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
