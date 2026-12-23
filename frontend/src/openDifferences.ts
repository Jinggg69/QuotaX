import { ref } from 'vue'
import { fetchDifferences, type Difference } from './reconciliation'

export const openDifferences = ref<Difference[]>()
let revision = 0

// 对账列表已包含待处理项时同步更新全局导航和工作台。
export function setOpen(items: Difference[] | undefined) {
  revision++
  openDifferences.value = items?.filter(item => item.status === 'OPEN')
}

// 刷新待处理差异，丢弃早于最近一次对账操作发出的请求。
export async function refreshOpen() {
  const current = ++revision
  try {
    const items = await fetchDifferences('OPEN')
    if (current === revision) setOpen(items)
  } catch {
    if (current === revision) setOpen(undefined)
  }
}
