import { api, change } from './api'
import { formatPoints } from './quota'

export type ReconActionType = 'RECHECK' | 'APPROVE_CAP' | 'REBUILD_DRAFT'

export interface Difference {
  id: string
  rule: string
  status: string
  expected: string
  actual: string
  evidenceIds: string[]
}

export interface ReconActionInput {
  type: ReconActionType
  operationId: string
  reason: string
}

const ruleLabels = new Map([
  ['OVER_CAP_CHARGE', '实算超预占'],
  ['OVERDUE_PENDING_REVIEW', '超期待核验'],
  ['RECEIPT_CALL_MISMATCH', '回执与调用冲突'],
  ['CALL_LEDGER_MISMATCH', '调用与流水不一致'],
  ['STATEMENT_LEDGER_MISMATCH', '账单与流水不一致'],
])

const statusLabels = new Map([
  ['OPEN', '待处理'],
  ['RESOLVED', '已解决'],
])

const actionLabels = new Map<ReconActionType, string>([
  ['RECHECK', '复核'],
  ['APPROVE_CAP', '按上限结算'],
  ['REBUILD_DRAFT', '重建草稿'],
])

// 按可选状态获取对账差异列表。
export function fetchDifferences(status = '') {
  const params = new URLSearchParams()
  if (status) params.set('status', status)
  return api<Difference[]>('/recon-diffs' + (params.size ? '?' + params : ''))
}

// 触发一次全量或指定入账日的对账扫描，返回最新差异列表。
export function scanReconciliation(date = '') {
  const params = new URLSearchParams()
  if (date) params.set('date', date)
  return change<Difference[]>('/recon-diffs/scan' + (params.size ? '?' + params : ''), 'POST')
}

// 对指定对账差异提交运营处理动作（复核、按上限结算或重建草稿）。
export function submitReconAction(diffId: string, input: ReconActionInput) {
  return change<Difference>(`/recon-diffs/${encodeURIComponent(diffId)}/actions`, 'POST', input)
}

// 返回对账规则的中文展示名称。
export function ruleLabel(rule: string) {
  return ruleLabels.get(rule) ?? rule
}

// 返回对账差异状态的中文标签。
export function diffStatusLabel(status: string) {
  return statusLabels.get(status) ?? status
}

// 返回运营处理动作的中文按钮文案。
export function actionLabel(type: ReconActionType) {
  return actionLabels.get(type) ?? type
}

// 按差异的规则和状态返回允许执行的处理动作列表。
export function availableActions(diff: Difference): ReconActionType[] {
  if (diff.status !== 'OPEN') return []
  if (diff.rule === 'OVER_CAP_CHARGE') return ['APPROVE_CAP', 'RECHECK']
  if (diff.rule === 'STATEMENT_LEDGER_MISMATCH') return ['REBUILD_DRAFT', 'RECHECK']
  return ['RECHECK']
}

// 将纯整数点数字段格式化为千分位点数文本，其余状态码原样展示。
export function formatMetricValue(value: string) {
  if (/^(0|[1-9][0-9]*)$/.test(value)) return `${formatPoints(value)} 点`
  return value
}

// 根据动作类型和差异内容生成提交前的业务影响说明。
export function actionDescription(type: ReconActionType, diff: Difference) {
  if (type === 'APPROVE_CAP') {
    const validNums = /^(0|[1-9][0-9]*)$/.test(diff.expected) && /^(0|[1-9][0-9]*)$/.test(diff.actual)
    if (validNums) {
      const capDiff = BigInt(diff.expected) - BigInt(diff.actual)
      return `将按预占上限 ${formatPoints(diff.actual)} 点完成结算，保留原算费用 ${formatPoints(diff.expected)} 点与差额 ${formatPoints(capDiff)} 点的审核记录。`
    }
    return '将按预占上限完成结算，并保留原算费用、差额与审核记录。'
  }
  if (type === 'REBUILD_DRAFT') {
    return '将按当前结算流水重新生成该入账日的草稿账单；若重建后核对一致，账单将自动发布为正式账单。'
  }
  if (diff.rule === 'OVERDUE_PENDING_REVIEW') {
    return '将立即重新向模拟/上游核验该笔调用回执并重新扫描；若已终态则自动关闭待办。'
  }
  return '将重新核对关联凭证并刷新差异状态；若问题已消除则自动关闭该待办。'
}

// 为每次差异处理动作生成独立的幂等操作号。
export function newActionOperationId(type: ReconActionType) {
  const bytes = crypto.getRandomValues(new Uint8Array(12))
  const hex = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')
  return `recon-${type.toLowerCase().replace('_', '-')}-${hex}`
}
