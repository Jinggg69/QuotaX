import { formatShanghaiTime } from './billing'
import { csvDocument, type CsvValue } from './csv'
import { auditLabels, differences, type BillIssue, type BillSummary, type ProviderBill } from './providerBills'

const lineStatus = { MATCHED: '自动匹配', OPEN: '待复核', REVIEWED: '已复核' }

// 按已查询的每日账单导出，未确认费用与真实零元保持可区分。
export function billSummaryCsv(rows: BillSummary[]) {
  return csvDocument([
    ['账单日期（上海）', '版本', '供应商费用（元）', '整日确认费用（元）', '待复核项', '核对状态'],
    ...rows.map(row => [row.date, row.version, row.billedCny, row.confirmedCny, row.openCount,
      row.openCount ? '待复核' : row.confirmedCny === null ? '无确认金额' : '已确认']),
  ])
}

// 每个问题日只导出一行，避免多模型重复累计同一天的调用数量。
export function billIssuesCsv(rows: BillIssue[]) {
  return csvDocument([
    ['账单日期（上海）', '版本', '问题', '涉及模型', '已结算调用', '未结束调用'],
    ...rows.map(row => [row.date, row.version, auditLabels[row.issue], row.models.join('、'), row.settled, row.pending]),
  ])
}

// 只导出正在查看的版本，逐模型保留金额、计量与复核依据，双方均无记录时仍保留账单日期和版本。
export function billDetailCsv(bill: ProviderBill) {
  const columns = ['账单日期（上海）', '版本', '供应商', '币种', '请求模型', '状态', '差异原因',
    '供应商费用（元）', '本地估算（元）', '差额（供应商减本地，元）', '模型确认费用（元）',
    '供应商输入 Token', '本地输入 Token', '供应商输出 Token', '本地输出 Token',
    '已结算调用', '未结束调用', '依据不足调用', '复核人', '复核时间（上海）', '复核依据']
  const rows: CsvValue[][] = [columns]
  const id = [bill.date, bill.version, bill.provider, bill.currency]
  if (!bill.lines.length) {
    rows.push([...id, null, '无模型明细', ...Array(columns.length - id.length - 2).fill(null)])
  }
  for (const line of bill.lines) {
    rows.push([...id, line.modelName, lineStatus[line.status], line.differences.map(key => differences[key]).join('、'),
      line.billedCny, line.estimatedCny, line.deltaCny, line.confirmedCny, line.billedInput, line.localInput,
      line.billedOutput, line.localOutput, line.settled, line.pending, line.incomplete,
      line.reviewedBy, line.reviewedAt ? formatShanghaiTime(line.reviewedAt) : null, line.reason])
  }
  return csvDocument(rows)
}
