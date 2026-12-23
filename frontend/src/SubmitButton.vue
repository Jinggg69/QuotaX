<script setup lang="ts">
import Icon from './Icon.vue'

defineProps<{
  pending: boolean
  success: boolean
  disabled?: boolean
  pendingLabel: string
  successLabel: string
}>()
</script>

<template>
  <button type="submit" class="submit-button" :class="{ success }" :disabled="pending || success || disabled"
    :aria-busy="pending && !success" aria-live="polite">
    <template v-if="success"><Icon name="check" :size="17" />{{ successLabel }}</template>
    <template v-else-if="pending"><span class="spinner" aria-hidden="true" />{{ pendingLabel }}</template>
    <slot v-else />
  </button>
</template>

<style scoped>
.submit-button { min-width: 7.6rem; transition: background-color .16s, transform .14s; }
.submit-button:enabled:active { transform: scale(.98); }
.submit-button[aria-busy=true], .submit-button.success { opacity: 1; }
.success { background: var(--success); }
.success .icon { animation: check-in .22s ease-out; }
.spinner { width: 1rem; height: 1rem; border: 2px solid #fff6; border-top-color: currentColor; border-radius: 50%; animation: spin .72s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
@keyframes check-in { from { opacity: 0; transform: scale(.5); } }
</style>
