import { ref } from 'vue'
import { api } from './api'
import type { Balance } from './quota'

export const quotaBalance = ref<Balance>()
let revision = 0

// 同步侧栏共享额度水位状态，供工作台、余额发放和演示页联动更新。
export function setQuotaBalance(balance: Balance | undefined) {
  revision++
  quotaBalance.value = balance
}

// 后台读取共享额度余额，丢弃早于最新更新发出的响应。
export async function refreshQuotaBalance() {
  const current = ++revision
  try {
    const balance = await api<Balance>('/quota')
    if (current === revision) setQuotaBalance(balance)
  } catch {
    // 侧栏水位作为辅助信息，读取失败时保留上次值或隐藏。
  }
}
