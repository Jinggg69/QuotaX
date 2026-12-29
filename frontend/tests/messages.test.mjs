import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'

const { module: { fetchDeliveries, retryDelivery, deliveryError, deliveryStates, fetchMonitor, deliveryTotals, waitingTime } } =
  await runnerImport('./src/messages.ts', { configFile: false })

// 全团队和单应用查询使用同一接口，保留分页、状态及取消信号。
test('投递记录按应用和状态查询', async t => {
  const calls = t.mock.method(globalThis, 'fetch', () => Promise.resolve(Response.json({ records: [] })))
  const { signal } = new AbortController()
  await fetchDeliveries('', '', 1, signal)
  await fetchDeliveries('test&1', 'FAILED', 2, signal)
  assert.equal(calls.mock.calls[0].arguments[0], '/admin/v1/messages?page=1')
  const [path, init] = calls.mock.calls[1].arguments
  assert.equal(path, '/admin/v1/messages?page=2&appId=test%261&status=FAILED')
  assert.equal(init.signal, signal)
})

// 切换趋势区间保留应用范围，超时筛选不传递不存在的消息状态。
test('投递监控和超时明细使用同一应用范围', async t => {
  const calls = t.mock.method(globalThis, 'fetch', () => Promise.resolve(Response.json({})))
  const { signal } = new AbortController()
  await fetchMonitor('', 7, signal)
  await fetchMonitor('a&b', 30, signal)
  await fetchDeliveries('a&b', 'OVERDUE', 3, signal)
  assert.deepEqual(calls.mock.calls.map(call => call.arguments[0]), [
    '/admin/v1/messages/monitor?days=7',
    '/admin/v1/messages/monitor?days=30&appId=a%26b',
    '/admin/v1/messages?page=3&appId=a%26b&overdueOnly=true',
  ])
  for (const call of calls.mock.calls) assert.equal(call.arguments[1].signal, signal)
})

// 成功率按消息总量而非每天的百分比均值计算，零分母与零成功分开显示。
test('成功率只统计已有投递结果的消息', () => {
  assert.deepEqual(deliveryTotals([
    { sent: 1, failed: 0, unfinished: 12 },
    { sent: 1, failed: 1, unfinished: 5 },
  ]), { sent: 2, failed: 1, unfinished: 17, rate: '66.67%' })
  assert.equal(deliveryTotals([{ sent: 0, failed: 0, unfinished: 1 }]).rate, '—')
  assert.equal(deliveryTotals([{ sent: 0, failed: 2, unfinished: 0 }]).rate, '0%')
  assert.equal(deliveryTotals([{ sent: 2, failed: 0, unfinished: 1 }]).rate, '100%')
  assert.equal(deliveryTotals([{ sent: 99999, failed: 1, unfinished: 0 }]).rate, '>99.99%')
  assert.equal(deliveryTotals([{ sent: 1, failed: 99999, unfinished: 0 }]).rate, '<0.01%')
})

// 等待时长使用服务端时刻，跨日、暂无积压和不足一分钟均有明确读数。
test('积压等待时长从首次入队开始计算', () => {
  const now = '2026-12-29T00:00:00Z'
  assert.equal(waitingTime(null, now), '—')
  assert.equal(waitingTime('2026-12-28T23:59:01Z', now), '59 秒')
  assert.equal(waitingTime('2026-12-28T23:58:59Z', now), '1 分 1 秒')
  assert.equal(waitingTime('2026-12-28T22:50:00Z', now), '1 小时 10 分')
  assert.equal(waitingTime('2026-12-26T22:50:00Z', now), '2 天 1 小时')
})

// 每次重试只提交所见轮次，冲突时不自动发起第二次写请求。
test('重试携带 CSRF 和原轮次，保留冲突状态', async t => {
  const calls = t.mock.method(globalThis, 'fetch', path => Promise.resolve(path.endsWith('/csrf')
    ? Response.json({ headerName: 'X-CSRF', token: 'test-only' })
    : Response.json({ message: '消息状态已变化' }, { status: 409 })))
  await assert.rejects(retryDelivery({ id: 'a/b', retryCount: 2, attempts: 5 }), { status: 409 })
  assert.equal(calls.mock.calls.length, 2)
  const [path, init] = calls.mock.calls[1].arguments
  assert.equal(path, '/admin/v1/messages/a%2Fb/retry')
  assert.equal(init.method, 'POST')
  assert.equal(init.headers.get('X-CSRF'), 'test-only')
  assert.deepEqual(JSON.parse(init.body), { retryCount: 2 })
})

// 已发布和已送达采用不同文案，未知错误不透传外部响应。
test('区分发布与送达并限制错误展示', () => {
  assert.equal(deliveryStates.PUBLISHED, '等待消费')
  assert.equal(deliveryStates.SENT, '已送达')
  assert.equal(deliveryError('HTTP_503'), '接收端返回 HTTP 503')
  assert.equal(deliveryError('TIMEOUT'), '接收端超时')
  assert.equal(deliveryError('HTTP_503 private'), '投递异常')
  assert.equal(deliveryError('constructor'), '投递异常')
})
