import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'

const { module: { validBudget, warningAmount, progressWidth, unreadBudgetAlerts,
  refreshBudgetAlerts, setUnreadBudgetAlerts } } = await runnerImport('./src/costBudget.ts', { configFile: false })

// 预算必须在可存储精度内，提前提醒不能与预算线重合。
test('拒绝零预算、隐式指数、超长金额和非法提醒比例', () => {
  for (const amount of ['', '0', '0.000', '01', '-1', '1e2', '0.0000000000001', '1'.repeat(27)]) {
    assert.equal(validBudget(amount, 80), false)
  }
  for (const percent of [0, 12.5, 100, NaN]) assert.equal(validBudget('1', percent), false)
  assert.equal(validBudget('0.000000000001', 1), true)
})

// 使用整数字符串保护预算和阈值精度。
test('预算阈值覆盖微小金额和大整数', () => {
  assert.equal(warningAmount('0.000000000001', 1), '0.00000000000001')
  assert.equal(warningAmount('100.000', 80), '80')
  assert.equal(warningAmount('9007199254740993', 50), '4503599627370496.5')
  assert.equal(warningAmount('0', 50), null)
})

// 图形不溢出容器，实际使用率仍由服务端单独展示。
test('进度条覆盖未知、精确小数及超支', () => {
  assert.equal(progressWidth(null), '0%')
  assert.equal(progressWidth('79.99'), '79.99%')
  assert.equal(progressWidth('140.01'), '100%')
})

// 退出或已读操作早于轮询回包时，不得还原过期的角标。
test('迟到的未读计数不能覆盖新状态', async t => {
  let finish
  t.mock.method(globalThis, 'fetch', () => new Promise(resolve => { finish = resolve }))
  const pending = refreshBudgetAlerts()
  setUnreadBudgetAlerts(0)
  finish(Response.json(5))
  await pending
  assert.equal(unreadBudgetAlerts.value, 0)
  setUnreadBudgetAlerts()
  assert.equal(unreadBudgetAlerts.value, undefined)
})
