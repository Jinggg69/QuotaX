import { shanghaiYesterday } from './billing'
import { validateBill, type BillInput, type ImportLine } from './providerBills'

const fields = ['provider', 'currency', 'date', 'modelName', 'billedCny', 'inputTokens', 'outputTokens']
export const billCsvHeader = fields.join(',')
export const batchDays = 31

// 模板七列均为单行标量，允许成对双引号，拒绝额外分隔符和多行内容。
function columns(row: string, position: number) {
  const values = row.split(',')
  if (values.length !== fields.length) throw new Error('第 ' + position + ' 行应有 7 列，请核对 CSV 模板。')
  return values.map(value => {
    const cell = value.trim()
    if (!cell.includes('"')) return cell
    if (!/^"[^"]*"$/.test(cell)) throw new Error('第 ' + position + ' 行引号格式错误。')
    return cell.slice(1, -1)
  })
}

// 按日期重组无序 CSV，保留物理行号和十进制原文，跳过缺失日期且不补空账单。
export function parseBillCsv(text: string, lastDay = shanghaiYesterday()): BillInput[] {
  const records = text.replace(/^\uFEFF/, '').split(/\r\n?|\n/)
  const header = columns(records[0], 1)
  const order = fields.map(field => header.indexOf(field))
  if (order.includes(-1)) throw new Error('第 1 行字段与模板不符，请保留且只保留模板中的 7 列。')
  const days = new Map<string, { lines: ImportLine[]; rows: number[] }>()
  for (let i = 1; i < records.length; i++) {
    if (!records[i].trim()) continue
    const values = columns(records[i], i + 1)
    const [provider, currency, date, modelName, billedCny, inputTokens, outputTokens] = order.map(index => values[index])
    if (provider !== 'deepseek' || currency !== 'CNY') {
      throw new Error('第 ' + (i + 1) + ' 行供应商须为 deepseek，币种须为 CNY。')
    }
    const day = days.get(date) ?? { lines: [], rows: [] }
    day.lines.push({ modelName, billedCny, inputTokens, outputTokens })
    day.rows.push(i + 1)
    if (day.lines.length > 100) throw new Error('第 ' + (i + 1) + ' 行超出每天 100 个模型的限制。')
    days.set(date, day)
    if (days.size > batchDays) throw new Error('每批最多导入 ' + batchDays + ' 天的账单。')
  }
  if (!days.size) throw new Error('请在表头下填写至少一行模型明细。')
  const bills = Array.from(days, ([date, day]) => validateBill({
    provider: 'deepseek', currency: 'CNY', date, lines: day.lines,
  }, lastDay, day.rows)).sort((a, b) => a.date.localeCompare(b.date))
  if (Date.parse(bills[bills.length - 1].date) - Date.parse(bills[0].date) >= batchDays * 86400000) {
    throw new Error('首尾日期跨度不能超过 ' + batchDays + ' 天，请拆分文件。')
  }
  return bills
}

// 在本地限制文件体积和编码，拒绝无效字节，避免替代字符被当作真实字段。
export async function readBillCsv(file: File) {
  if (!/\.csv$/i.test(file.name) || file.size > 1024 * 1024) {
    throw new Error('请选择不超过 1 MB 的 CSV 文件。')
  }
  const bytes = await file.arrayBuffer()
  let content: string
  try {
    content = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
  } catch {
    throw new Error('文件编码无效，请另存为 UTF-8 格式的 CSV。')
  }
  return parseBillCsv(content)
}
