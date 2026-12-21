import { computed, ref, watch, type Ref } from 'vue'
import { change, errorMessage } from './api'

interface CallEstimate {
  estimatedInputTokens: number
  maxOutputTokens: number
  reservedPoints: string
  availablePoints: string
  shortfallPoints: string
  affordableMaxOutputTokens: number | null
  estimatedCny: string | null
}

// 只对可编辑且有效的调用参数试算，修改参数、正式提交或离开页面时取消旧请求。
export function useCallEstimate(
  route: Ref<'summary' | 'classify'>, content: Ref<string>, limit: Ref<number | ''>, operation: Ref<string>,
) {
  const estimate = ref<CallEstimate>()
  const estimating = ref(false)
  const estimateError = ref('')
  const refresh = ref(0)
  const parameters = computed(() => ({
    text: content.value,
    maxOutputTokens: route.value === 'summary' ? limit.value : undefined,
  }))
  const validation = computed(() => {
    const text = content.value.trim()
    if (!text) return '请填写需要处理的文本。'
    if (Array.from(text).length > (route.value === 'summary' ? 4000 : 2000)) return '正文超过当前处理方式的长度限制。'
    if (route.value === 'summary' && (!limit.value || !Number.isInteger(limit.value) || limit.value < 1 || limit.value > 2000)) {
      return '最大输出 Token 须为 1 至 2000 的整数。'
    }
    return ''
  })
  const insufficient = computed(() => !!estimate.value && BigInt(estimate.value.shortfallPoints) > 0n)

  // 参数变化立即隐藏过时余额，连续输入只发送最后一份正文，试算超时允许正式提交。
  watch([parameters, operation, refresh], ([body, requestKey], _, onCleanup) => {
    estimate.value = undefined
    estimateError.value = ''
    estimating.value = false
    if (requestKey || validation.value) return

    estimating.value = true
    const controller = new AbortController()
    const path = '/calls/' + route.value + '/estimate'
    let active = true
    const timer = window.setTimeout(async () => {
      const timeout = window.setTimeout(() => controller.abort(), 8000)
      try {
        const result = await change<CallEstimate>(path, 'POST', body, controller.signal)
        if (active) estimate.value = result
      } catch (failure) {
        if (active) estimateError.value = controller.signal.aborted ? '请求超时' : errorMessage(failure)
      } finally {
        window.clearTimeout(timeout)
        if (active) estimating.value = false
      }
    }, 300)
    onCleanup(() => {
      active = false
      window.clearTimeout(timer)
      controller.abort()
    })
  })

  // 发放额度后可在原页面刷新试算，无需改动正文。
  function refreshEstimate() {
    refresh.value++
  }

  return { parameters, validation, estimate, estimating, estimateError, insufficient, refreshEstimate }
}
