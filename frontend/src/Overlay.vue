<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, useId } from 'vue'
import Icon from './Icon.vue'

defineProps<{ title: string; kind?: 'menu' | 'confirm' | 'wide'; locked?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const dialog = ref<HTMLDialogElement>()
const heading = useId()

// 原生模态框负责限制焦点、屏蔽背景以及关闭时恢复触发按钮的焦点。
onMounted(() => dialog.value?.showModal())

// 切页或卸载时释放模态状态。
onBeforeUnmount(() => dialog.value?.close())
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" :aria-labelledby="heading" class="overlay" :class="kind"
      @cancel.prevent="!locked && emit('close')" @click.self="!locked && emit('close')">
      <div class="overlay-inner">
        <header class="overlay-heading">
          <h2 :id="heading">{{ title }}</h2>
          <button type="button" class="icon-button" :disabled="locked" aria-label="关闭" @click="emit('close')">
            <Icon name="close" :size="21" />
          </button>
        </header>
        <div class="overlay-content"><slot /></div>
      </div>
    </dialog>
  </Teleport>
</template>

<style scoped>
.overlay { position: fixed; inset: 0 0 0 auto; margin: 0; padding: 0; width: min(490px, 100%); height: 100dvh; max-height: 100dvh; max-width: 100%; border: none; color: var(--text); background: var(--bg); box-shadow: -8px 0 36px #18233614; }
.overlay::backdrop { background: #12192355; }
.overlay[open] { animation: slide-in .16s ease-out; }
.wide { width: min(860px, 100%); }
.menu { inset: 0 auto 0 0; width: min(310px, 90vw); --shift: -24px; }
.confirm { margin: auto; inset: 0; height: auto; width: min(420px, 92vw); border-radius: 12px; --shift: 0; }
.overlay-inner { height: 100%; display: flex; flex-direction: column; }
.overlay-heading { display: flex; justify-content: space-between; padding: 1rem var(--pad); align-items: center; border-bottom: 1px solid var(--line); gap: .75rem; }
.overlay-heading h2 { margin: 0; font-size: 1.1rem; }
.overlay-content { padding: var(--pad); flex: 1; overflow-y: auto; overflow-wrap: anywhere; overscroll-behavior: contain; }
.menu .overlay-content { display: flex; flex-direction: column; padding: 1rem; }
@keyframes slide-in { from { opacity: 0; transform: translateX(var(--shift, 24px)); } }
</style>
