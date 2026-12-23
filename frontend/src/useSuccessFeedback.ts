import { onScopeDispose, ref } from 'vue'

// 短暂显示已确认的操作结果；离开页面后取消后续弹窗操作。
export function useSuccessFeedback() {
  const succeeded = ref(false)
  let timer: ReturnType<typeof setTimeout> | undefined
  let disposed = false

  // 仅在成功回执到达后调用，反馈结束时恢复按钮并执行界面切换。
  function showSuccess(after?: () => void) {
    if (disposed) return
    clearTimeout(timer)
    succeeded.value = true
    timer = setTimeout(() => {
      succeeded.value = false
      after?.()
    }, after ? 800 : 1500)
  }

  // 避免延迟回调在组件卸载后打开详情。
  onScopeDispose(() => {
    disposed = true
    clearTimeout(timer)
  })
  return { succeeded, showSuccess }
}
