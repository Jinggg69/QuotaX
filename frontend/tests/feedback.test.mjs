import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runnerImport } from 'vite'
import { effectScope } from 'vue'

const { module: { useSuccessFeedback } } = await runnerImport('./src/useSuccessFeedback.ts', { configFile: false })
const { module: { metricLabels, formatMetricValue } } = await runnerImport('./src/reconciliation.ts', { configFile: false })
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

// 核对超预占的两个金额含义，避免将预占点数误读为上游实算费用。
test('差异列表与确认框按规则标注实算和预占上限', () => {
  assert.deepEqual(metricLabels('OVER_CAP_CHARGE'), { expected: '实算', actual: '预占上限' })
  assert.deepEqual(metricLabels('STATEMENT_LEDGER_MISMATCH'), { expected: '期望值', actual: '实际值' })
  assert.equal(formatMetricValue('TERMINAL'), '调用已结束')
  assert.equal(formatMetricValue('DEEPSEEK_PENDING_REVIEW'), 'DeepSeek 待核验')
  assert.equal(formatMetricValue('9007199254740993'), '9,007,199,254,740,993 点')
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
