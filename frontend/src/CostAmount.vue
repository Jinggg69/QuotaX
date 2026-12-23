<script setup lang="ts">
import { decimal, money, type ModelCost } from './cost'
import { callStatusLabel } from './billing'
import Icon from './Icon.vue'

defineProps<{ cost: ModelCost; controls: string; exact?: boolean }>()
const open = defineModel<boolean>('open', { default: false })
</script>

<template>
  <button v-if="cost.estimatedCny !== null" type="button" class="cost-toggle" :aria-controls="controls"
    :aria-expanded="open" :title="'¥' + decimal(cost.estimatedCny)" @click="open = !open">
    <span class="sr-only">估算费用明细</span>
    {{ exact ? '¥' + decimal(cost.estimatedCny) : money(cost.estimatedCny, 4) }}
    <Icon name="down" :size="16" />
  </button>
  <span v-else-if="cost.status === 'SETTLED'" class="badge badge-warning">依据不足</span>
  <span v-else class="muted">{{ cost.status === 'RELEASED' ? '已释放' : callStatusLabel(cost.status) }}</span>
</template>

<style scoped>
.cost-toggle { max-width: 100%; padding: .28rem .36rem; color: var(--selection-text); background: transparent; border: 0; font: 600 .94rem/1.4 var(--mono); overflow-wrap: anywhere; }
.cost-toggle:hover, .cost-toggle[aria-expanded=true] { background: var(--data-soft); }
.cost-toggle .icon { transition: transform .26s cubic-bezier(.2, .8, .25, 1); }
.cost-toggle[aria-expanded=true] .icon { transform: rotate(180deg); }
</style>
