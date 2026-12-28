import { api, change } from './api'
import { shanghaiYesterday } from './billing'
import { decimal } from './cost'

const path = '/provider-bills'
export const batchDays = 31
export const differences = {
  MISSING_PROVIDER: '供应商缺少明细',
  MISSING_LOCAL: '本地缺少调用',
  PENDING: '调用未结束',
  INCOMPLETE: '本地依据不足',
  USAGE_MISMATCH: 'Token 用量不符',
  AMOUNT_MISMATCH: '费用不符',
}

export interface BillSummary {
  date: string
  version: number
  openCount: number
  billedCny: string | null
  confirmedCny: string | null
}

export const auditLabels = {
  MISSING: '未导入账单',
  CHANGED: '本地用量变化',
  OPEN: '差异待复核',
}

export interface BillIssue {
  date: string
  issue: keyof typeof auditLabels
  version: number | null
  settled: number
  pending: number
  models: string[]
}

export interface BillAudit {
  startDate: string
  endDate: string
  usageDays: number
  importedDays: number
  issues: BillIssue[]
}

export interface BillLine {
  modelName: string
  status: 'MATCHED' | 'OPEN' | 'REVIEWED'
  differences: (keyof typeof differences)[]
  billedCny: string | null
  billedInput: string | null
  billedOutput: string | null
  settled: number
  pending: number
  incomplete: number
  estimatedCny: string | null
  localInput: string | null
  localOutput: string | null
  deltaCny: string | null
  confirmedCny: string | null
  reviewedBy: string | null
  reason: string | null
  reviewedAt: string | null
}

export interface ProviderBill extends BillSummary {
  provider: 'deepseek'
  currency: 'CNY'
  operation: 'IMPORT' | 'CORRECT' | 'RECHECK'
  operatorName: string
  createdAt: string
  lines: BillLine[]
}

export interface ImportLine {
  modelName: string
  billedCny: string
  inputTokens: string
  outputTokens: string
}

export interface BillInput {
  provider: 'deepseek'
  currency: 'CNY'
  date: string
  lines: ImportLine[]
}

export interface BatchReceipt {
  importedCount: number
  unchangedCount: number
  bills: BillSummary[]
}

export interface RecheckReceipt {
  updatedCount: number
  unchangedCount: number
  bills: BillSummary[]
}

export interface BillQuery {
  startDate: string
  endDate: string
  openOnly: boolean
}

// 固定按上海已结束的自然日查询，避免在其他时区偏移一天。
export function billRange(days: number, endDate = shanghaiYesterday()): BillQuery {
  const start = new Date(endDate + 'T00:00:00Z')
  start.setUTCDate(start.getUTCDate() - days + 1)
  return { startDate: start.toISOString().slice(0, 10), endDate, openOnly: false }
}

// 逐行或逐日按万亿分之一元累加供应商费用，缺失金额不补零。
export function billedTotal(rows: Pick<BillSummary, 'billedCny'>[]) {
  let total: bigint | undefined
  for (const { billedCny } of rows) {
    if (billedCny === null) continue
    const [whole, fraction = ''] = billedCny.split('.')
    total = (total ?? 0n) + BigInt(whole + fraction.padEnd(12, '0'))
  }
  if (total === undefined) return null
  const digits = total.toString().padStart(13, '0')
  return decimal(digits.slice(0, -12) + '.' + digits.slice(-12))
}

// 更正时只带回供应商提供的数据，避免将本地独有的记录当成供应商费用。
export function importedLines(bill: ProviderBill): ImportLine[] {
  return bill.lines.flatMap(line => line.billedCny === null ? [] : [{
    modelName: line.modelName, billedCny: line.billedCny,
    inputTokens: line.billedInput ?? '', outputTokens: line.billedOutput ?? '',
  }])
}

// 仅接受标准字段，避免将文件中夹带的凭据、复核结果或替换版本传给服务端。
function exactFields(value: unknown, keys: string[]): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key))
}

// 文件和手填表单共用精确字符串校验，批量文件按原始行号定位错误。
export function validateBill(value: unknown, lastDay = shanghaiYesterday(), sourceRows?: number[]): BillInput {
  if (!exactFields(value, ['provider', 'currency', 'date', 'lines'])
    || value.provider !== 'deepseek' || value.currency !== 'CNY' || !Array.isArray(value.lines)) {
    throw new Error('请使用 DeepSeek 人民币账单模板，保留模板中的字段。')
  }
  const date = value.date
  if (typeof date !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(date) || date < '1970-01-01'
    || date > lastDay || !Number.isFinite(Date.parse(date)) || new Date(date).toISOString().slice(0, 10) !== date) {
    throw new Error((sourceRows ? '第 ' + sourceRows[0] + ' 行日期无效。' : '') + '请选择已结束的上海自然日。')
  }
  if (value.lines.length > 100) throw new Error('每天最多导入 100 个模型。')
  const models = new Set<string>()
  const lines = value.lines.map((row, index) => {
    const label = '第 ' + (sourceRows?.[index] ?? index + 1) + ' 行'
    if (!exactFields(row, ['modelName', 'billedCny', 'inputTokens', 'outputTokens'])) {
      throw new Error(label + '的字段与模板不一致。')
    }
    const { modelName, billedCny, inputTokens, outputTokens } = row
    if (typeof modelName !== 'string' || !/^[a-z0-9][a-z0-9._-]{0,127}$/.test(modelName)) {
      throw new Error(label + '的模型名无效，请使用小写字母、数字、点、短横线或下划线。')
    }
    if (models.has(modelName)) throw new Error(label + '的模型重复，请先汇总同一模型的费用和用量。')
    models.add(modelName)
    if (typeof billedCny !== 'string' || !/^(0|[1-9]\d{0,25})(\.\d{1,12})?$/.test(billedCny)) {
      throw new Error(label + '的费用须为非负十进制字符串，最多 26 位整数和 12 位小数。')
    }
    const count = /^(0|[1-9]\d{0,29})$/
    if (typeof inputTokens !== 'string' || !count.test(inputTokens)
      || typeof outputTokens !== 'string' || !count.test(outputTokens)) {
      throw new Error(label + '的输入、输出 Token 须为不超过 30 位的非负整数字符串。')
    }
    return { modelName, billedCny, inputTokens, outputTokens }
  })
  return { provider: 'deepseek', currency: 'CNY', date, lines }
}

// 以查询时提交的条件加载每日账单和待复核数量。
export function fetchBills(query: BillQuery, signal: AbortSignal) {
  const params = new URLSearchParams({ ...query, openOnly: String(query.openOnly) })
  return api<BillSummary[]>(path + '?' + params, { signal })
}

// 检查整个日期范围，不沿用账单列表的待复核过滤条件。
export function auditBills({ startDate, endDate }: BillQuery, signal: AbortSignal) {
  const params = new URLSearchParams({ startDate, endDate })
  return api<BillAudit>(path + '/audit?' + params, { signal })
}

// 省略版本时获取当前账单，显式版本只用于历史回看。
export function fetchBill(date: string, version?: number) {
  return api<ProviderBill>(path + '/' + date + (version ? '?version=' + version : ''))
}

// 更正必须使用打开更正表单时的版本，普通导入不能覆盖旧账单。
export function importBill(input: BillInput, replacesVersion?: number) {
  return change<ProviderBill>(path, 'POST', { ...input, replacesVersion })
}

// 只提交校验后的每日数据，整批核对不携带原始文件或更正版本。
export function importBillBatch(bills: BillInput[]) {
  return change<BatchReceipt>(path + '/batch', 'POST', { bills })
}

// 用最新本地计量依据重新核对当日账单。
export function recheckBill(date: string) {
  return change<ProviderBill>(path + '/' + date + '/recheck', 'POST')
}

// 批量重核仅发送选中的日期和检查时版本，不回传模型、用量或金额。
export function recheckBillBatch(days: BillIssue[]) {
  if (!days.length || days.length > batchDays || new Set(days.map(row => row.date)).size !== days.length
    || days.some(row => row.issue !== 'CHANGED' || !row.version || row.version < 1 || !Number.isInteger(row.version))) {
    throw new Error('请从本地用量变化的日期中选择 1 至 ' + batchDays + ' 份不同的账单。')
  }
  const bills = days.map(({ date, version }) => ({ date, version }))
  return change<RecheckReceipt>(path + '/batch/recheck', 'POST', { bills })
}

// 按账单版本与模型提交差异复核依据。
export function reviewBill(bill: ProviderBill, modelName: string, reason: string) {
  return change<ProviderBill>(path + '/' + bill.date + '/review', 'POST', {
    version: bill.version, modelName, reason,
  })
}
