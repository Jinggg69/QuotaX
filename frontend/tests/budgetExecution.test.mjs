import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'

const { module: { executionDates, rangeError, overBudget, executionState, executionCsv, fetchExecution } } =
  await runnerImport('./src/budgetExecution.ts', { configFile: false })

// 校验自然月、闰年和跨年范围，不受客户端时区影响。
test('预算执行报表按上海日期计算快捷区间', () => {
  assert.deepEqual(executionDates('week', '2026-01-02'), { startDate: '2025-12-27', endDate: '2026-01-02' })
  assert.deepEqual(executionDates('month', '2026-03-01'), { startDate: '2026-01-31', endDate: '2026-03-01' })
  assert.deepEqual(executionDates('current', '2026-03-29'), { startDate: '2026-03-01', endDate: '2026-03-29' })
  assert.deepEqual(executionDates('previous', '2024-03-01'), { startDate: '2024-02-01', endDate: '2024-02-29' })
  assert.deepEqual(executionDates('previous', '2026-01-31'), { startDate: '2025-12-01', endDate: '2025-12-31' })
})

// 九十天按首尾都包含计算，不能查询未来和非法日期。
test('报表日期范围与接口约束一致', () => {
  const today = '2026-04-01'
  assert.equal(rangeError({ startDate: '2026-01-01', endDate: '2026-03-31' }, today), '')
  for (const [startDate, endDate] of [['2026-01-01', today], ['2026-02-29', today], ['', today],
    ['2026-03-01', '2026-02-01'], [today, '2026-04-02']]) {
    assert.ok(rangeError({ startDate, endDate }, today))
  }
})

const day = {
  date: '2026-12-25', budget: { version: 4, dailyCny: '100', enabled: true, warningPercent: 80 },
  estimated: { amountCny: '100.000000000001', remainingCny: '-0.000000000001', usedPercent: '100.00', level: 'LIMIT' },
  confirmed: { amountCny: null, remainingCny: null, usedPercent: null, level: null },
  pendingCount: 0, missingCount: 2, estimatedCount: 100, billVersion: 2,
}

// 使用率展示为相同的 100% 时仍按精确金额区分超支与用尽。
test('精确识别微小超支、刚好用尽与未核实的费用', () => {
  assert.equal(overBudget(day, 'estimated'), '0.000000000001')
  assert.equal(executionState(day, 'estimated'), '已超支')
  assert.equal(executionState(day, 'confirmed'), '暂无确认')
  const exact = { ...day, estimated: { ...day.estimated, amountCny: '100', remainingCny: '0' } }
  assert.equal(overBudget(exact, 'estimated'), null)
  assert.equal(executionState(exact, 'estimated'), '已用尽')
  assert.equal(executionState({ ...day, budget: null }, 'estimated'), '未设置')
})

// 导出时转义引号、换行与可能触发公式的应用名称，未知金额留空。
test('CSV 区分费用依据并保持原始小数精度', () => {
  const csv = executionCsv([day], 'estimated', 'a', ' =SUM("x",1)\n运营')
  assert.ok(csv.startsWith('\uFEFF'))
  assert.ok(csv.includes(`"' =SUM(""x"",1)\n运营"`))
  assert.ok(csv.includes('"100.000000000001","100.00","0.000000000001","已超支"'))
  assert.ok(csv.endsWith('"100","2","0"\r\n'))
  const confirmed = executionCsv([day], 'confirmed', '', '')
  assert.ok(confirmed.includes('"80","","","","暂无确认","2"'))
  assert.ok(!confirmed.includes('100.000000000001'))
})

// 应用编号、日期和取消信号必须随区间查询传递。
test('按当前应用读取执行报表，导出无需重新查询', async t => {
  const { signal } = new AbortController()
  const calls = t.mock.method(globalThis, 'fetch', () => Promise.resolve(Response.json({ days: [] })))
  const dates = executionDates('week', day.date)
  await fetchExecution(dates, 'alpha+beta', signal)
  const [path, options] = calls.mock.calls[0].arguments
  assert.equal(path, '/admin/v1/cost-budget/execution?startDate=2026-12-19&endDate=2026-12-25&appId=alpha%2Bbeta')
  assert.equal(options.signal, signal)
  executionCsv([day], 'estimated', '', '')
  assert.equal(calls.mock.calls.length, 1)
})
