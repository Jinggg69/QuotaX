import { ref, watch, type Ref } from 'vue'
import type { Overview } from './overview'

// 只对同一上海日期内的调用增量做过渡，首次读取、跨日和修正直接显示接口值。
export function useCallCount(report: Ref<Overview | undefined>) {
  const displayed = ref(report.value?.callsToday)
  const counting = ref(false)
  const reduced = matchMedia('(prefers-reduced-motion: reduce)')

  // 连续刷新时从当前显示值继续，切页或新数据到达时取消旧动画。
  watch(report, (next, previous, onCleanup) => {
    const from = displayed.value
    if (!next || !previous || next.today !== previous.today || from === undefined
      || next.callsToday <= previous.callsToday || reduced.matches) {
      counting.value = false
      displayed.value = next?.callsToday
      return
    }
    counting.value = true
    const start = performance.now()
    // 用缓出曲线更新整数，系统开启减少动态效果时立即结束。
    const update = (now: number) => {
      const progress = reduced.matches ? 1 : Math.max(0, Math.min(1, (now - start) / 580))
      displayed.value = Math.round(from + (next.callsToday - from) * (1 - (1 - progress) ** 3))
      if (progress < 1) frame = requestAnimationFrame(update)
      else counting.value = false
    }
    let frame = requestAnimationFrame(update)
    onCleanup(() => cancelAnimationFrame(frame))
  })
  return { displayed, counting }
}
