import { ref, watch } from 'vue'

// 根据实际选中项定位背景，兼容路由跳转、分段按钮换行和侧栏折叠。
export function useSelection() {
  const host = ref<HTMLElement>()
  watch(host, (element, _, onCleanup) => {
    if (!element) return
    let previous: HTMLElement | undefined

    // 仅在切换选项时滑动，布局变化时让背景紧跟控件。
    const align = () => {
      const active = element.querySelector<HTMLElement>('[aria-current="page"], [aria-pressed="true"]')
      const style = element.style
      if (!active) {
        previous = undefined
        element.classList.remove('sliding')
        style.removeProperty('--selection-width')
        return
      }
      const { offsetLeft, offsetTop, offsetWidth, offsetHeight } = active
      const position = `translate(${offsetLeft}px, ${offsetTop}px)`
      if (previous === active && style.getPropertyValue('--selection-position') === position
        && style.getPropertyValue('--selection-width') === offsetWidth + 'px'
        && style.getPropertyValue('--selection-height') === offsetHeight + 'px') return
      element.classList.toggle('sliding', !!previous && previous !== active)
      previous = active
      style.setProperty('--selection-position', position)
      style.setProperty('--selection-width', offsetWidth + 'px')
      style.setProperty('--selection-height', offsetHeight + 'px')
    }

    const changes = new MutationObserver(align)
    changes.observe(element, { subtree: true, attributeFilter: ['aria-current', 'aria-pressed'] })
    const sizes = new ResizeObserver(align)
    sizes.observe(element)
    for (const child of element.children) sizes.observe(child)
    align()
    onCleanup(() => {
      changes.disconnect()
      sizes.disconnect()
    })
  }, { flush: 'post' })
  return host
}
