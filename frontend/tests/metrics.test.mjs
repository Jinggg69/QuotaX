import { test } from 'node:test'
import assert from 'node:assert/strict'
import { runnerImport } from 'vite'

const { module: { summarizeSpending } } = await runnerImport('./src/overview.ts', { configFile: false })
const { module: { relativeChange, rateChange } } = await runnerImport('./src/analysis.ts', { configFile: false })
const { module: { money } } = await runnerImport('./src/cost.ts', { configFile: false })

// 验证跨年和缺失日期的补零逻辑，避免浮点精度影响今日实扣与应用排行。
test('消费趋势按上海入账日汇总，并保留大整数精度', () => {
  const report = {
    today: '2027-01-03',
    spending: [
      { bookDay: '2026-12-27', appId: 'a', chargedPoints: '100' },
      { bookDay: '2026-12-28', appId: 'a', chargedPoints: '7' },
      { bookDay: '2027-01-03', appId: 'b', chargedPoints: '9007199254740993' },
      { bookDay: '2027-01-03', appId: 'a', chargedPoints: '2' },
    ],
  }
  const week = summarizeSpending(report, 7)
  assert.equal(week.days.length, 7)
  assert.deepEqual(week.days[0], { date: '2026-12-28', points: 7n })
  assert.deepEqual(week.days[4], { date: '2027-01-01', points: 0n })
  assert.equal(week.today, 9007199254740995n)
  assert.equal(week.total, 9007199254741002n)
  assert.deepEqual(week.ranking.map(row => row.points), [9007199254740993n, 9n])
  assert.equal(summarizeSpending(report, 30).total, week.total + 100n)
})

// 验证排行榜只截断展示项，比例仍按全部实扣计算。
test('应用前五名的占比分母包含榜外应用', () => {
  const today = '2024-03-01'
  const spending = Array.from('abcdef', appId => ({ bookDay: today, appId, chargedPoints: '5' }))
  const report = summarizeSpending({ today, spending }, 7)
  assert.equal(report.days[5].date, '2024-02-29')
  assert.equal(report.ranking.length, 5)
  assert.equal(report.ranking[0].percent, 16.7)
  assert.equal(report.total, 30n)
})

// 核对上期无分母、极小金额、零费用和降幅的文案。
test('环比区分未知、零、持平和涨跌', () => {
  assert.equal(relativeChange(null, '1'), '—')
  assert.equal(relativeChange('1', null), '—')
  assert.equal(relativeChange('1', '0.000'), '—')
  assert.equal(relativeChange('0', '0.01'), '−100.0%')
  assert.equal(relativeChange('0.000000125', '0.0000001'), '+25.0%')
  assert.equal(relativeChange('12.0', '12.000'), '持平')
  assert.equal(relativeChange('9007199254740992', '9007199254740993'), '降幅不足 0.1%')
})

// 缓存命中率采用百分点差，避免显示相对增幅。
test('命中率比较按百分点计算', () => {
  assert.equal(rateChange('60.01', '58.91'), '+1.10 个百分点')
  assert.equal(rateChange('0', '0.01'), '−0.01 个百分点')
  assert.equal(rateChange(null, '0'), '—')
})

// 验证金额格式化保留字符串精度、进位和极小正额的阈值展示。
test('金额格式化按指定位数四舍五入并标示极小正额', () => {
  assert.equal(money(null), '—')
  assert.equal(money('0'), '¥0.00')
  assert.equal(money('0.000000'), '¥0.00')
  assert.equal(money('18.715092'), '¥18.72')
  assert.equal(money('8.23464'), '¥8.23')
  assert.equal(money('9.995'), '¥10.00')
  assert.equal(money('0.000289'), '<¥0.01')
  assert.equal(money('0.0099'), '<¥0.01')
  assert.equal(money('0.000289', 4), '¥0.0003')
  assert.equal(money('0.000012', 4), '<¥0.0001')
})
