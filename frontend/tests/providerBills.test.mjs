import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'

const { module: { billRange, billedTotal, importedLines, validateBill } } = await runnerImport(
  './src/providerBills.ts', { configFile: false },
)
const line = { modelName: 'deepseek-flash', billedCny: '0.000000000001', inputTokens: '9007199254740993', outputTokens: '0' }
const bill = { provider: 'deepseek', currency: 'CNY', date: '2024-02-29', lines: [line] }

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
