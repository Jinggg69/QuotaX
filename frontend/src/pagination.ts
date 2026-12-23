import { computed, ref, watch, type Ref } from 'vue'

// 翻页后从新页首行继续阅读，同时处理表格内部、整页和抽屉的滚动位置。
export function revealPage(region?: HTMLElement) {
  if (!region) return
  region.scrollTop = 0
  region.focus({ preventScroll: true })
  region.scrollIntoView({ block: 'start', behavior: 'instant' })
}

// 将已取回的列表按页展示，切换查询结果后回到第一页。
export function usePages<T>(items: Readonly<Ref<T[]>>, size = 10) {
  const region = ref<HTMLElement>()
  const page = ref(1)
  const rows = computed(() => items.value.slice((page.value - 1) * size, page.value * size))
  watch(items, () => { page.value = 1 })
  // 数据本身更新时只重置页码，主动翻页才移动焦点。
  function changePage(next: number) {
    page.value = next
    revealPage(region.value)
  }
  return { page, size, rows, region, changePage }
}
