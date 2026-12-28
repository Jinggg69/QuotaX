import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'

const { module: { auditBills, billRange, billedTotal, importedLines, recheckBillBatch, validateBill } } = await runnerImport(
  './src/providerBills.ts', { configFile: false },
)
const { module: { billCsvHeader, parseBillCsv, readBillCsv } } = await runnerImport(
  './src/providerBillCsv.ts', { configFile: false },
)
const { module: { billDetailCsv, billIssuesCsv, billSummaryCsv } } = await runnerImport(
  './src/providerBillReports.ts', { configFile: false },
)
const line = { modelName: 'deepseek-flash', billedCny: '0.000000000001', inputTokens: '9007199254740993', outputTokens: '0' }
const bill = { provider: 'deepseek', currency: 'CNY', date: '2024-02-29', lines: [line] }
const row = 'deepseek,CNY,2024-02-29,deepseek-flash,0.000000000001,9007199254740993,0'

// 核算上海日期区间的首尾边界，覆盖闰年。
test('最近账期包含首尾两天', () => {
  assert.deepEqual(billRange(2, '2024-03-01'), { startDate: '2024-02-29', endDate: '2024-03-01', openOnly: false })
  assert.equal(billRange(1, bill.date).startDate, bill.date)
})

// 费用按固定精度相加，缺失金额与真实零元分开处理。
test('汇总不丢失微小金额和大整数', () => {
  assert.equal(billedTotal([{ billedCny: null }]), null)
  assert.equal(billedTotal([{ billedCny: null }, { billedCny: '0' }]), '0')
  assert.equal(billedTotal([{ billedCny: '9007199254740993.1' }, line]), '9007199254740993.100000000001')
  assert.equal(billedTotal(Array(1000).fill({ billedCny: '0.000453' })), '0.453')
})

// 精确传输金额和用量，允许无供应商记录的日期进入空账单确认流程。
test('标准账单有效且字段保持原精度', () => {
  assert.deepEqual(validateBill(bill, bill.date), bill)
  assert.deepEqual(validateBill({ ...bill, lines: [] }, bill.date).lines, [])
})

// 禁止文件自行指定更正目标或附加无关字段。
test('拒绝日期、币种、字段和模型重复等问题', () => {
  for (const changes of [
    { provider: 'mock' }, { currency: 'USD' }, { date: '2023-02-29' }, { date: '2024-03-01' },
    { replacesVersion: 2 }, { lines: [line, line] }, { lines: [null] }, { lines: Array(101).fill(line) },
  ]) assert.throws(() => validateBill({ ...bill, ...changes }, bill.date))
})

// 数值输入不接受隐式浮点转换、超出数据库精度或负数。
test('拒绝非法用量和金额', () => {
  for (const changes of [
    { extra: 'x' }, { modelName: 'Model X' }, { inputTokens: 100 }, { outputTokens: '-1' },
    { billedCny: 0.1 }, { billedCny: '1e-5' }, { billedCny: '0.0000000000001' }, { billedCny: '-1' },
  ]) assert.throws(() => validateBill({ ...bill, lines: [{ ...line, ...changes }] }, bill.date))
})

// 只还原供应商导入列，绝不使用本地估算补齐缺失明细。
test('更正表单保留零元并排除本地独有行', () => {
  const result = importedLines({ lines: [
    { modelName: 'a', billedCny: null, estimatedCny: '2' },
    { modelName: 'b', billedCny: '0', billedInput: '13', billedOutput: '8', reviewedBy: 'ops' },
  ] })
  assert.deepEqual(result, [{ modelName: 'b', billedCny: '0', inputTokens: '13', outputTokens: '8' }])
})

// 跳过空行和缺失日期，无序多日明细按上海日期分组，精度与单日导入一致。
test('CSV 正确处理 BOM、引号、乱序表头和闰年', () => {
  const rows = [billCsvHeader, row, '', row.replace('02-29', '01-30'), row.replace('flash', 'pro')]
  const text = rows.map(record => record ? record.split(',').reverse().map(x => '"' + x + '"').join(',') : '').join('\r\n')
  const result = parseBillCsv('\uFEFF' + text + '\r\n', bill.date)
  assert.deepEqual(result.map(b => b.date), ['2024-01-30', '2024-02-29'])
  assert.deepEqual(result[0].lines, [line])
  assert.deepEqual(result[1].lines, [line, { ...line, modelName: 'deepseek-pro' }])
  assert.equal(billedTotal(result.flatMap(b => b.lines)), '0.000000000003')
})

// 原始行号包含表头和空白行，同日重复明细、计量错误和币种混用均不可提交。
test('CSV 逐行校验且标出原文件行号', () => {
  for (const invalid of [row, row.replace('CNY', 'USD'), row.replace('deepseek,', 'mock,'),
    row.replace('02-29', '02-30'), row.replace('02-29', '03-01'), row + ',extra',
    row.replace('flash', 'pro').replace('0.000000000001', '9e-4'), row.replace('flash', 'pro') + 'x',
    row.replace('flash', 'pro"'), row.replace('flash', 'pro').replace('9007199254740993', '-1')]) {
    assert.throws(() => parseBillCsv([billCsvHeader, row, '', invalid].join('\n'), bill.date), /第 4 行/)
  }
})

// 模板不能携带凭据或指定替换版本，拒绝空文件、错列和超过一个月的日期范围。
test('CSV 拒绝无效表头和超出日期限制的文件', () => {
  for (const header of ['', billCsvHeader + ',key', billCsvHeader.replace('currency', 'provider'),
    billCsvHeader.replace('modelName', 'replacesVersion')]) {
    assert.throws(() => parseBillCsv(header + '\n' + row, bill.date), /第 1 行/)
  }
  assert.throws(() => parseBillCsv(billCsvHeader + '\n\n'), /至少一行/)
  assert.throws(() => parseBillCsv([billCsvHeader, row, row.replace('02-29', '01-29')].join('\n')), /31 天/)
  const models = Array.from({ length: 101 }, (_, i) => row.replace('flash', 'model-' + i))
  assert.throws(() => parseBillCsv([billCsvHeader, ...models].join('\n')), /第 102 行/)
})

// 只接受大小和编码均合法的 CSV，防止浏览器静默替换损坏字节。
test('本地文件读取拒绝超限或非 UTF-8 内容', async () => {
  const input = billCsvHeader + '\n' + row
  assert.deepEqual(await readBillCsv(new File([input], 'BILL.CSV')), [bill])
  await assert.rejects(readBillCsv(new File([input], 'bill.json')), /1 MB/)
  await assert.rejects(readBillCsv(new File([new Uint8Array(1024 * 1024 + 1)], 'bill.csv')), /1 MB/)
  await assert.rejects(readBillCsv(new File([new Uint8Array([255, 254, 0])], 'bill.csv')), /UTF-8/)
})

// 即使从待复核列表发起检查，也必须覆盖整个日期范围且允许取消过期请求。
test('账期检查只读请求独立于列表状态', async t => {
  const controller = new AbortController()
  const calls = t.mock.method(globalThis, 'fetch', () => Promise.resolve(Response.json({ issues: [] })))
  const report = await auditBills({ ...billRange(2, '2024-03-01'), openOnly: true }, controller.signal)
  assert.deepEqual(report.issues, [])
  assert.equal(calls.mock.calls.length, 1)
  const [url, options] = calls.mock.calls[0].arguments
  assert.equal(url, '/admin/v1/provider-bills/audit?startDate=2024-02-29&endDate=2024-03-01')
  assert.equal(options.signal, controller.signal)
  assert.equal(options.method ?? 'GET', 'GET')
})

// 只允许提交版本明确且有变化的账单，禁止提交整份账期检查明细和越界日期集合。
test('批量重核仅上送勾选的日期和版本', async t => {
  const first = { date: '2024-02-26', issue: 'CHANGED', version: 3, models: ['a'], settled: 1, pending: 0 }
  const next = { ...first, date: '2024-02-29', version: 4 }
  const calls = t.mock.method(globalThis, 'fetch', url => Promise.resolve(Response.json(
    url.endsWith('/csrf') ? { headerName: 'X-CSRF-TOKEN', token: 'test-only' } : { updatedCount: 2 },
  )))
  for (const choices of [[], [first, first], [{ ...first, version: 0 }], [{ ...first, issue: 'OPEN' }],
    [{ ...first, issue: 'MISSING', version: null }], Array.from({ length: 32 }, (_, i) => ({ ...first, date: String(i) }))]) {
    assert.throws(() => recheckBillBatch(choices))
  }
  assert.equal(calls.mock.calls.length, 0)
  assert.equal((await recheckBillBatch([first, next])).updatedCount, 2)
  assert.equal(calls.mock.calls.length, 2)
  const [url, options] = calls.mock.calls[1].arguments
  assert.equal(url, '/admin/v1/provider-bills/batch/recheck')
  assert.equal(options.method, 'POST')
  assert.equal(options.headers.get('X-CSRF-TOKEN'), 'test-only')
  assert.deepEqual(JSON.parse(options.body), { bills: [
    { date: first.date, version: 3 }, { date: next.date, version: 4 },
  ] })
})

// 汇总导出按可见日期逐行保留未知费用、真实零值和微小金额。
test('账单汇总 CSV 明确区分缺失、待复核和已确认', () => {
  const data = billSummaryCsv([
    { date: '2025-01-03', version: 3, openCount: 2, billedCny: '0.000000000001', confirmedCny: null },
    { date: '2025-01-02', version: 2, openCount: 0, billedCny: '0', confirmedCny: '0' },
    { date: '2025-01-01', version: 1, openCount: 0, billedCny: null, confirmedCny: null },
  ])
  assert.ok(data.startsWith('\uFEFF'))
  assert.ok(data.includes('"2025-01-03","3","0.000000000001","","2","待复核"\r\n'))
  assert.ok(data.includes('"2025-01-02","2","0","0","0","已确认"\r\n'))
  assert.ok(data.endsWith('"2025-01-01","1","","","0","无确认金额"\r\n'))
})

// 缺少账单的版本保持空白，一天涉及多个模型时不重复累计本地调用。
test('问题 CSV 每天只有一条记录', () => {
  const data = billIssuesCsv([{
    date: '2025-01-01', version: null, issue: 'MISSING', settled: 3, pending: 2, models: ['a', 'b'],
  }])
  assert.ok(data.endsWith('"2025-01-01","","未导入账单","a、b","3","2"\r\n'))
  assert.equal(data.split('\r\n').length, 3)
})

// 明细导出保留负数、原始 Token 和复核证据，文本中的引号、换行与公式前缀不可破坏表格。
test('指定版本明细 CSV 保留精度并转义外部文本', () => {
  const sample = { ...bill, version: 7, lines: [{
    ...line, status: 'REVIEWED', differences: ['AMOUNT_MISMATCH'], billedInput: line.inputTokens,
    estimatedCny: '0.000000000002', deltaCny: '-0.000000000001', confirmedCny: '0.000000000001',
    reviewedBy: '@ops', reviewedAt: '2025-01-01T16:01:02Z', reason: '  =SUM("a,b")\n核实',
  }] }
  const data = billDetailCsv(sample)
  assert.ok(data.includes('"2024-02-29","7","deepseek","CNY","deepseek-flash","已复核","费用不符"'))
  assert.ok(data.includes('"-0.000000000001","0.000000000001","9007199254740993"'))
  assert.ok(data.includes('"\u0027@ops"'))
  assert.ok(data.includes('00:01:02'))
  assert.ok(data.endsWith('"\u0027  =SUM(""a,b"")\n核实"\r\n'))
  const [fields, empty] = billDetailCsv({ ...sample, lines: [] }).split('\r\n')
  assert.ok(empty.includes('"2024-02-29","7","deepseek","CNY","","无模型明细"'))
  assert.equal(fields.split(',').length, empty.split(',').length)
})
