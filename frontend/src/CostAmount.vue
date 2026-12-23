<script setup lang="ts">
import { decimal, money, type ModelCost } from './cost'
import { callStatusLabel, formatShanghaiTime } from './billing'

defineProps<{ cost: ModelCost; expanded?: boolean }>()
</script>

<template>
  <details v-if="cost.estimatedCny !== null" class="cost-detail" :open="expanded">
    <summary :title="'¥' + decimal(cost.estimatedCny)">
      {{ expanded ? '¥' + decimal(cost.estimatedCny) : money(cost.estimatedCny, 4) }}
    </summary>
    <p v-if="!expanded">精确估算 ¥{{ decimal(cost.estimatedCny) }}</p>
    <p>{{ cost.periodName === 'PEAK' ? '高峰' : '空闲' }} · {{ cost.priceVersion }} 版</p>
    <p>{{ cost.source }}</p>
    <p>{{ cost.generatedAt ? '生成' : '按发起时间估算' }} {{ formatShanghaiTime(cost.generatedAt || cost.calledAt) }}</p>
    <p>每百万 Token 单价（元）</p>
    <p>命中 {{ decimal(cost.hitPrice) }} · 未命中 {{ decimal(cost.missPrice) }} · 输出 {{ decimal(cost.outputPrice) }}</p>
  </details>
  <span v-else-if="cost.status === 'SETTLED'" class="badge badge-warning">依据不足</span>
  <span v-else class="muted">{{ cost.status === 'RELEASED' ? '已释放' : callStatusLabel(cost.status) }}</span>
</template>

<style scoped>
.cost-detail summary { cursor: pointer; font: 600 .94rem var(--mono); }
.cost-detail p { color: var(--muted); font-size: .82rem; white-space: normal; overflow-wrap: anywhere; max-width: 16rem; min-width: min(10rem, 100%); }
.cost-detail p:first-of-type { margin-top: .5rem; }
</style>
