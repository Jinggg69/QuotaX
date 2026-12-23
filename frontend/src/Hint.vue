<script setup lang="ts">
import { ref, useId } from 'vue'
import Icon from './Icon.vue'

withDefaults(defineProps<{ text: string; label?: string }>(), { label: '查看说明' })
const id = useId()
const trigger = ref<HTMLButtonElement>()
const tip = ref<HTMLDivElement>()

// 弹出说明气泡时贴近触发按钮定位，并在可视窗口内防裁切。
function position(event: Event) {
  const toggle = event as ToggleEvent
  if (toggle.newState !== 'open' || !trigger.value || !tip.value) return
  const button = trigger.value.getBoundingClientRect()
  const panel = tip.value.getBoundingClientRect()
  const margin = 12
  const left = Math.min(Math.max(margin, button.left - 8), window.innerWidth - panel.width - margin)
  const below = button.bottom + 8 + panel.height <= window.innerHeight - margin
  const top = below ? button.bottom + 8 : Math.max(margin, button.top - panel.height - 8)
  tip.value.style.left = `${left}px`
  tip.value.style.top = `${top}px`
}
</script>

<template>
  <span class="hint">
    <button ref="trigger" type="button" class="hint-trigger" :popovertarget="id" :aria-label="label" :title="text">
      <Icon name="info" :size="14" />
    </button>
    <div :id="id" ref="tip" popover="auto" class="hint-popover" @toggle="position">
      {{ text }}
    </div>
  </span>
</template>

<style scoped>
.hint { display: inline-flex; align-items: center; vertical-align: middle; margin-left: .2rem; }
.hint-trigger {
  display: inline-flex; align-items: center; justify-content: center;
  padding: .15rem; border: 0; border-radius: 50%;
  background: transparent; color: var(--subtle); opacity: .82;
}
.hint-trigger:hover { background: var(--selected); color: var(--text); opacity: 1; }
.hint-popover {
  position: fixed; inset: auto; margin: 0;
  max-width: min(21rem, calc(100vw - 1.5rem));
  padding: .58rem .78rem; border: 0; border-radius: var(--radius);
  background: var(--primary); color: #f4f5f7;
  font-size: .79rem; font-weight: 400; line-height: 1.55;
  box-shadow: 0 8px 24px #1018272e; overflow-wrap: anywhere;
}
</style>
