<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, useId } from 'vue'
import Icon from './Icon.vue'

const props = defineProps<{ title: string; kind?: 'menu' | 'confirm' | 'wide'; locked?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const dialog = ref<HTMLDialogElement>()
const heading = useId()
const closing = ref(false)

// 退出期间保持原生模态和焦点约束，动效结束或被取消后只通知一次。
async function dismiss() {
  const panel = dialog.value
  if (!panel || props.locked || closing.value) return
  closing.value = true
  await nextTick()
  await Promise.allSettled(panel.getAnimations().map(animation => animation.finished))
  if (panel.open) emit('close')
}

// 原生模态框负责限制焦点、屏蔽背景以及关闭时恢复触发按钮的焦点。
onMounted(() => dialog.value?.showModal())

// 切页或卸载时释放模态状态。
onBeforeUnmount(() => dialog.value?.close())
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" :aria-labelledby="heading" class="overlay" :class="[kind, { closing }]"
      @cancel.prevent="dismiss" @click.self="dismiss">
      <div class="overlay-inner" :inert="closing">
        <header class="overlay-heading">
          <h2 :id="heading">{{ title }}</h2>
          <button type="button" class="icon-button" :disabled="locked" aria-label="关闭" @click="dismiss">
            <Icon name="close" :size="21" />
          </button>
        </header>
        <div class="overlay-content"><slot :dismiss="dismiss" /></div>
      </div>
    </dialog>
  </Teleport>
</template>

<style scoped>
.overlay { position: fixed; inset: 0 0 0 auto; margin: 0; padding: 0; width: min(490px, 100%); height: 100dvh; max-height: 100dvh; max-width: 100%; border: none; color: var(--text); background: var(--bg); box-shadow: -8px 0 36px #18233614; }
.overlay[open] { transition: transform .26s cubic-bezier(.19, .82, .24, 1), opacity .2s; }
.overlay::backdrop { background: #13213242; transition: opacity .19s ease-out; }
.overlay.closing { transform: translateX(var(--shift, 100%)) scale(var(--scale, 1)); opacity: 0; transition: transform .2s ease-in, opacity .2s ease-in; }
.overlay.closing::backdrop { opacity: 0; }
@starting-style {
  .overlay[open] { transform: translateX(var(--shift, 100%)) scale(var(--scale, 1)); opacity: .6; }
  .overlay[open]::backdrop { opacity: 0; }
}
.wide { width: min(860px, 100%); }
.menu { inset: 0 auto 0 0; width: min(310px, 90vw); --shift: -100%; }
.confirm { margin: auto; inset: 0; height: fit-content; max-height: 90dvh; width: min(420px, 92vw); border-radius: var(--surface-radius); --shift: 0; --scale: .97; }
.overlay-inner { height: 100%; display: flex; flex-direction: column; }
.overlay-heading { display: flex; justify-content: space-between; padding: 1rem var(--pad); align-items: center; border-bottom: 1px solid var(--line); gap: .75rem; }
.overlay-heading h2 { margin: 0; font-size: 1.1rem; }
.overlay-content { padding: var(--pad); flex: 1; overflow-y: auto; overflow-wrap: anywhere; overscroll-behavior: contain; }
.menu .overlay-content { display: flex; flex-direction: column; padding: 1rem; }
.confirm .overlay-inner { height: auto; max-height: 90dvh; }
</style>
