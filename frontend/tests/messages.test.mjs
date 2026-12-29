import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'

const { module: { fetchDeliveries, retryDelivery, deliveryError, deliveryStates } } =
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
