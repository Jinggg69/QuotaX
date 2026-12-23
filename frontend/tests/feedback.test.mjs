import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'
import { effectScope, nextTick, ref } from 'vue'

const { module: { useSuccessFeedback } } = await runnerImport('./src/useSuccessFeedback.ts', { configFile: false })
const { module: { useCallCount } } = await runnerImport('./src/useCallCount.ts', { configFile: false })
const { module: { isDeepSeekModel } } = await runnerImport('./src/model.ts', { configFile: false })

// 明确的供应商优先于名称，避免本地模拟或相似前缀被误标。
test('DeepSeek 模型识别兼容版本名和供应商别名', () => {
  assert.equal(isDeepSeekModel('DeepSeek-V4.1-Flash-1214'), true)
  assert.equal(isDeepSeekModel('deepseek-chat'), true)
  assert.equal(isDeepSeekModel('alias', 'deepseek'), true)
  assert.equal(isDeepSeekModel('deepseek-chat', 'mock'), false)
  assert.equal(isDeepSeekModel('DeepSeeker'), false)
  assert.equal(isDeepSeekModel('全部模型'), false)
})

// 手动推进动画帧，覆盖连续刷新、跨日、缺失数据和减少动态效果。
test('工作台仅滚动同日增长的调用笔数，离开时取消动画', async t => {
  const scope = effectScope()
  const report = ref()
  const reduced = { matches: false }
  let frame
  globalThis.matchMedia = () => reduced
  globalThis.requestAnimationFrame = callback => { frame = callback; return 1 }
  globalThis.cancelAnimationFrame = () => { frame = undefined }
  t.after(() => {
    scope.stop()
    delete globalThis.matchMedia
    delete globalThis.requestAnimationFrame
    delete globalThis.cancelAnimationFrame
  })
  const { displayed, counting } = scope.run(() => useCallCount(report))
  // 模拟服务端更新汇总。
  async function refresh(callsToday, today = '2026-12-22') {
    report.value = callsToday === undefined ? undefined : { today, callsToday }
    await nextTick()
  }
  await refresh(1086)
  assert.equal(displayed.value, 1086)
  await refresh(1186)
  assert.equal(counting.value, true)
  frame(performance.now() + 100)
  const mid = displayed.value
  assert.ok(mid > 1086 && mid < 1186)
  await refresh(1200)
  assert.equal(displayed.value, mid)
  frame(performance.now() + 600)
  assert.equal(displayed.value, 1200)
  assert.equal(counting.value, false)
  await refresh(1100)
  assert.equal(displayed.value, 1100)
  await refresh(1300, '2026-12-23')
  assert.equal(displayed.value, 1300)
  await refresh(undefined)
  assert.equal(displayed.value, undefined)
  await refresh(0)
  reduced.matches = true
  await refresh(20)
  assert.equal(displayed.value, 20)
  reduced.matches = false
  await refresh(40)
  assert.ok(frame)
  scope.stop()
  assert.equal(frame, undefined)
})

// 使用独立的 Vue 作用域模拟页面挂载和离开，虚拟计时器控制回执停留时间。
function setup(t) {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const scope = effectScope()
  t.after(() => scope.stop())
  return { scope, ...scope.run(useSuccessFeedback) }
}

// 发放成功时保留对勾，短暂提示结束后恢复按钮。
test('发放成功提示到期后清除', t => {
  const { succeeded, showSuccess } = setup(t)
  assert.equal(succeeded.value, false)
  showSuccess()
  t.mock.timers.tick(1499)
  assert.equal(succeeded.value, true)
  t.mock.timers.tick(1)
  assert.equal(succeeded.value, false)
})

// 先完成成功反馈，再打开账单明细或关闭创建框。
test('成功提示结束后只执行一次界面切换', t => {
  const { succeeded, showSuccess } = setup(t)
  const next = t.mock.fn()
  showSuccess(next)
  t.mock.timers.tick(799)
  assert.equal(next.mock.callCount(), 0)
  assert.equal(succeeded.value, true)
  t.mock.timers.tick(1)
  assert.equal(succeeded.value, false)
  assert.equal(next.mock.callCount(), 1)
  t.mock.timers.tick(2000)
  assert.equal(next.mock.callCount(), 1)
})

// 切页后忽略已排队的弹窗和迟到的接口回执。
test('离开页面后取消界面切换并忽略后续回执', t => {
  const { scope, showSuccess } = setup(t)
  const next = t.mock.fn()
  showSuccess(next)
  scope.stop()
  t.mock.timers.tick(1000)
  showSuccess(next)
  t.mock.timers.tick(1000)
  assert.equal(next.mock.callCount(), 0)
})
