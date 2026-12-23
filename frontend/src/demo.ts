import { change } from './api'
import type { CallRecord } from './billing'

export type DemoRoute = 'summary' | 'classify'
export type DemoScenario = 'SUCCESS' | 'FREE_FAILURE' | 'TIMEOUT_RECOVERY' | 'OVER_CAP'

export interface DemoCallInput {
  appId: string
  requestKey: string
  routeCode: DemoRoute
  scenario: DemoScenario
  parameters: {
    text: string
    maxOutputTokens: number | null
  }
}

export interface DemoPreset {
  id: string
  title: string
  caseId: string
  hint: string
  routeCode: DemoRoute
  scenario: DemoScenario
  text: string
  maxOutputTokens: number | null
}

export const demoScenarios: { value: DemoScenario; label: string; summaryOnly?: boolean }[] = [
  { value: 'SUCCESS', label: '正常成功结算' },
  { value: 'FREE_FAILURE', label: '明确失败释放（免扣费）' },
  { value: 'TIMEOUT_RECOVERY', label: '超时挂起（待后台恢复）' },
  { value: 'OVER_CAP', label: '实算超预占（待人工复核）', summaryOnly: true },
]

export const demoPresets: DemoPreset[] = [
  {
    id: 'summary-success',
    title: '正常摘要扣费',
    caseId: 'AC-02',
    hint: '预占 30 点 → 实扣 18 点',
    routeCode: 'summary',
    scenario: 'SUCCESS',
    text: '0123456789',
    maxOutputTokens: 10,
  },
  {
    id: 'classify-success',
    title: '按次分类扣费',
    caseId: 'AC-08',
    hint: '固定预占并实扣 5 点',
    routeCode: 'classify',
    scenario: 'SUCCESS',
    text: '客户工单分类验证',
    maxOutputTokens: null,
  },
  {
    id: 'free-failure',
    title: '明确失败释放',
    caseId: 'AC-05',
    hint: '预占 30 点后全额退回',
    routeCode: 'summary',
    scenario: 'FREE_FAILURE',
    text: '0123456789',
    maxOutputTokens: 10,
  },
  {
    id: 'timeout-recovery',
    title: '超时待恢复',
    caseId: 'AC-06',
    hint: '冻结 30 点，到期后由后台核验结算',
    routeCode: 'summary',
    scenario: 'TIMEOUT_RECOVERY',
    text: '0123456789',
    maxOutputTokens: 10,
  },
  {
    id: 'over-cap',
    title: '实算超预占',
    caseId: 'AC-12',
    hint: '预占 30 点、回执 35 点，转对账审批',
    routeCode: 'summary',
    scenario: 'OVER_CAP',
    text: '0123456789',
    maxOutputTokens: 10,
  },
]

// 提交运营演示调用，触发与生产调用一致的预占、上游模拟与结算链路。
export function submitDemoCall(input: DemoCallInput) {
  return change<CallRecord>('/demo/calls', 'POST', input)
}

// 按路由与参数实时估算服务端预占点数，便于演示前核对余额变化。
export function estimateReservePoints(routeCode: DemoRoute, text: string, maxOutputTokens: number | null) {
  const trimmed = text.trim()
  if (!trimmed) return null
  if (routeCode === 'classify') return 5n
  if (maxOutputTokens === null || !Number.isInteger(maxOutputTokens) || maxOutputTokens < 1) return null
  const codePoints = BigInt(Array.from(trimmed).length)
  return codePoints + BigInt(maxOutputTokens) * 2n
}

// 为新的演示请求生成随机幂等请求号。
export function newDemoRequestKey(routeCode: DemoRoute) {
  const bytes = crypto.getRandomValues(new Uint8Array(8))
  const hex = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')
  return `demo-${routeCode}-${hex}`
}

// 返回演示场景对应的中文标签。
export function scenarioLabel(scenario: DemoScenario) {
  return demoScenarios.find(item => item.value === scenario)?.label ?? scenario
}
