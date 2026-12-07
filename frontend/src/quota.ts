import { api } from './api'

export interface Balance {
  available: string
  held: string
  version: string
}

export interface GrantInput {
  operationId: string
  points: string
  reason: string
}

export interface GrantReceipt {
  operationId: string
  ledgerId: string
  balance: Balance
}

export interface LedgerEntry {
  id: string
  reference: string
  action: string
  before: Balance
  after: Balance
  chargedPoints: string
  bookedAt: string
  bookDay: string
}

export const MAX_GRANT_POINTS = 9223372036854775807n
const pointsFormat = new Intl.NumberFormat('zh-CN')

// 格式化整数点数，保留超过 JavaScript 安全整数范围的精度。
export function formatPoints(value: string | bigint) {
  return pointsFormat.format(BigInt(value))
}

// 按应用和上海时间入账日查询共享账户流水。
export function fetchLedger(appId = '', date = '') {
  const params = new URLSearchParams()
  if (appId) params.set('appId', appId)
  if (date) params.set('date', date)
  return api<LedgerEntry[]>('/ledger' + (params.size ? '?' + params : ''))
}
