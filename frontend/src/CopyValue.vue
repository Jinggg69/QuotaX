<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import Icon from './Icon.vue'

const props = defineProps<{ value: string; label: string; compact?: boolean; buttonOnly?: boolean }>()
const state = ref<'idle' | 'done' | 'manual'>('idle')
const expanded = ref(false)
const short = computed(() => props.compact && props.value.length > 15
  ? props.value.slice(0, 6) + '…' + props.value.slice(-5) : props.value)
let timer: ReturnType<typeof setTimeout> | undefined
let attempt = 0

// 值变化或离开页面时丢弃未完成的复制回执。
function reset() {
  attempt++
  clearTimeout(timer)
  state.value = 'idle'
  expanded.value = false
}
watch(() => props.value, reset)
onUnmounted(reset)

// 只对最后一次复制完整值的结果给出反馈，权限受限时提示手动选择。
async function copy() {
  clearTimeout(timer)
  const current = ++attempt
  state.value = 'idle'
  try {
    await navigator.clipboard.writeText(props.value)
    if (current !== attempt) return
    state.value = 'done'
    timer = setTimeout(() => { state.value = 'idle' }, 1600)
  } catch {
    if (current === attempt) state.value = 'manual'
  }
}
</script>

<template>
  <span class="trace-cell">
    <button v-if="!buttonOnly && short !== value && state !== 'manual'" type="button" class="reference-toggle"
      :title="value" :aria-expanded="expanded" :aria-label="(expanded ? '收起' : '展开') + label" @click="expanded = !expanded">
      <code>{{ expanded ? value : short }}</code>
    </button>
    <code v-else-if="!buttonOnly">{{ value }}</code>
    <button type="button" class="icon-button" :class="{ copied: state === 'done', 'with-label': buttonOnly }"
      :title="'复制' + label" :aria-label="'复制' + label" @click="copy">
      <span class="copy-symbol">
        <Icon class="pages" name="copy" :size="16" />
        <Icon class="tick" name="check" :size="16" />
      </span>
      <span v-if="buttonOnly">{{ state === 'done' ? '已复制' : '复制' }}</span>
    </button>
    <span role="status" :class="state === 'manual' ? 'muted' : 'sr-only'">{{
      state === 'done' ? '已复制' : state === 'manual' ? '请选中文本手动复制' : ''
    }}</span>
  </span>
</template>

<style scoped>
.trace-cell .with-label { min-width: 89px; border-color: var(--line-strong); padding: .43rem .6rem; }
.trace-cell .icon-button.copied { color: var(--success); background: var(--success-soft); border-color: transparent; }
.copy-symbol { display: grid; }
.copy-symbol .icon { grid-area: 1 / 1; }
.pages { transition: transform .16s ease-out, opacity .14s; }
.copied .pages { transform: scale(.6) rotate(-15deg); opacity: 0; }
.tick { stroke-dasharray: 24; stroke-dashoffset: 24; stroke-width: 2.4; transition: stroke-dashoffset .14s; }
.copied .tick { stroke-dashoffset: 0; transition: stroke-dashoffset .23s .08s ease-out; }
.reference-toggle { color: inherit; font: inherit; padding: .15rem 0; border: none; background: transparent; min-width: 0; max-width: 100%; text-align: left; }
.reference-toggle:hover { text-decoration: underline; text-underline-offset: .18rem; }
</style>
