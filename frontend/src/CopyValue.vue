<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import Icon from './Icon.vue'

const props = defineProps<{ value: string; label: string; compact?: boolean; buttonOnly?: boolean }>()
const state = ref<'idle' | 'done' | 'manual'>('idle')
const expanded = ref(false)
const short = computed(() => props.compact && props.value.length > 15
  ? props.value.slice(0, 6) + '…' + props.value.slice(-5) : props.value)
let timer: ReturnType<typeof setTimeout> | undefined

// 值变化时清除上一项的复制提示。
watch(() => props.value, () => { state.value = 'idle'; expanded.value = false })

// 只在用户点击时复制完整值，权限受限时提示手动选择文本。
async function copy() {
  clearTimeout(timer)
  const value = props.value
  try {
    await navigator.clipboard.writeText(value)
    if (value !== props.value) return
    state.value = 'done'
    timer = setTimeout(() => { state.value = 'idle' }, 1600)
  } catch {
    if (value === props.value) state.value = 'manual'
  }
}

// 退出详情页时取消复制反馈计时。
onUnmounted(() => clearTimeout(timer))
</script>

<template>
  <span class="trace-cell">
    <button v-if="!buttonOnly && short !== value && state !== 'manual'" type="button" class="reference-toggle"
      :title="value" :aria-expanded="expanded" :aria-label="(expanded ? '收起' : '展开') + label" @click="expanded = !expanded">
      <code>{{ expanded ? value : short }}</code>
    </button>
    <code v-else-if="!buttonOnly">{{ value }}</code>
    <button type="button" class="icon-button" :class="{ copied: state === 'done' }"
      :title="'复制' + label" :aria-label="'复制' + label" @click="copy">
      <Icon :name="state === 'done' ? 'check' : 'copy'" :size="15" />
      <span v-if="buttonOnly">{{ state === 'done' ? '已复制' : '复制' }}</span>
    </button>
    <span role="status" :class="state === 'manual' ? 'muted' : 'sr-only'">{{
      state === 'done' ? '已复制' : state === 'manual' ? '请选中文本手动复制' : ''
    }}</span>
  </span>
</template>

<style scoped>
.reference-toggle { color: inherit; font: inherit; padding: .15rem 0; border: none; background: transparent; min-width: 0; max-width: 100%; text-align: left; }
.reference-toggle:hover { text-decoration: underline; text-underline-offset: .18rem; }
</style>
