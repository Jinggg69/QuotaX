import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'

const { module: { validBudget, warningAmount, progressWidth, unreadBudgetAlerts, fetchAlerts, fetchAlertDetail, resolveAlert,
  fetchBudgetHistory, refreshBudgetAlerts, setUnreadBudgetAlerts } } = await runnerImport('./src/costBudget.ts', { configFile: false })

// 从预警进入时限制可见版本，直接查看则从最新设置开始。
test('设置记录以预警关联版本为查询上界', async t => {
  const controller = new AbortController()
  const calls = t.mock.method(globalThis, 'fetch', () => Promise.resolve(Response.json({ records: [] })))
  await fetchBudgetHistory(undefined, controller.signal)
  await fetchBudgetHistory(7, controller.signal)
  assert.equal(calls.mock.calls[0].arguments[0], '/admin/v1/cost-budget/history')
  assert.equal(calls.mock.calls[1].arguments[0], '/admin/v1/cost-budget/history?throughVersion=7')
  assert.equal(calls.mock.calls[1].arguments[1].signal, controller.signal)
})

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

// 已读通知也可能尚待处置，筛选请求不能混用两种条件。
test('预警筛选分别传递阅读状态和处置状态', async t => {
  const controller = new AbortController()
  const calls = t.mock.method(globalThis, 'fetch', () => Promise.resolve(Response.json({ records: [] })))
  for (const filter of ['all', 'unread', 'unresolved']) {
    await fetchAlerts(filter, 2, controller.signal)
    const [path, options] = calls.mock.calls.at(-1).arguments
    const query = new URL(path, 'http://localhost').searchParams
    assert.equal(query.get('unreadOnly'), String(filter === 'unread'))
    assert.equal(query.get('unresolvedOnly'), String(filter === 'unresolved'))
    assert.equal(query.get('page'), '2')
    assert.equal(options.signal, controller.signal)
  }
})

// 查看证据不触发写入，提交时仅发送处置说明与 CSRF 令牌。
test('处置请求不携带客户端指定的操作人和费用', async t => {
  const calls = t.mock.method(globalThis, 'fetch', path => Promise.resolve(Response.json(
    path.endsWith('/session/csrf') ? { headerName: 'X-CSRF', token: 'test-only' } : { alert: { id: 'sample' } },
  )))
  await fetchAlertDetail('sample', new AbortController().signal)
  assert.equal(calls.mock.calls.length, 1)
  assert.equal(calls.mock.calls[0].arguments[0], '/admin/v1/cost-budget/alerts/sample')
  await resolveAlert('sample', '  已定位原因  ')
  assert.equal(calls.mock.calls.length, 3)
  const [path, options] = calls.mock.calls.at(-1).arguments
  assert.equal(path, '/admin/v1/cost-budget/alerts/sample/resolve')
  assert.equal(options.method, 'POST')
  assert.deepEqual(JSON.parse(options.body), { note: '已定位原因' })
  assert.equal(options.headers.get('X-CSRF'), 'test-only')
})
