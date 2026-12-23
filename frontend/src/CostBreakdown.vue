<script setup lang="ts">
import { computed } from 'vue'
import { formatShanghaiTime } from './billing'
import { decimal, type ModelCost } from './cost'

const props = defineProps<{ cost: ModelCost; open: boolean }>()

// 保留原始计量与报价精度，未提供的计量不能按零展示。
const items = computed(() => [
  { label: '缓存命中', tokens: props.cost.cacheHit, price: props.cost.hitPrice },
  { label: '缓存未命中', tokens: props.cost.cacheMiss, price: props.cost.missPrice },
  { label: '输出', tokens: props.cost.outputTokens, price: props.cost.outputPrice },
])
</script>

<template>
  <div class="cost-breakdown" :aria-hidden="!open">
    <div class="clip">
      <div class="basis">
        <div class="heading">
          <strong>精确估算 ¥{{ decimal(cost.estimatedCny) }}</strong>
          <span>{{ cost.periodName === 'PEAK' ? '高峰' : '空闲' }} · {{ cost.priceVersion }} 版 · {{ cost.source }}</span>
        </div>
        <div class="prices">
          <div v-for="item in items" :key="item.label">
            <span>{{ item.label }}</span>
            <span>{{ item.tokens?.toLocaleString('zh-CN') ?? '—' }} Token</span>
            <b>{{ item.price === null ? '—' : '¥' + decimal(item.price) }}</b>
          </div>
        </div>
        <div class="foot">
          <span>单价按每百万 Token 计</span>
          <span>{{ cost.generatedAt ? '生成' : '按发起时间估算' }} {{ formatShanghaiTime(cost.generatedAt || cost.calledAt) }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.cost-breakdown { display: grid; grid-template-rows: 0fr; transition: grid-template-rows .26s cubic-bezier(.2, .8, .25, 1); }
.cost-breakdown[aria-hidden=false] { grid-template-rows: 1fr; }
.clip { min-height: 0; overflow: hidden; container-type: inline-size; }
.basis {
  padding: .8rem .9rem; background: var(--canvas); border-radius: var(--radius);
  text-align: left; font-size: .82rem; color: var(--muted); overflow-wrap: anywhere;
  opacity: 0; transform: translateY(-5px); transition: opacity .22s, transform .26s ease-out;
}
[aria-hidden=false] .basis { opacity: 1; transform: none; }
.heading, .foot { display: flex; justify-content: space-between; flex-wrap: wrap; gap: .25rem 1rem; font-size: .77rem; }
strong, b { font-weight: 600; color: var(--text); font-size: .84rem; }
.prices { margin-block: .7rem; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: .5rem; }
.prices > div { display: grid; gap: .12rem; }
.prices span + span { color: var(--text); }
@container (max-width: 32rem) {
  .prices { grid-template-columns: 1fr; }
  .prices > div { grid-template-columns: 5.2em 1fr auto; gap: .35rem; align-items: baseline; }
  .prices b { max-width: 32cqi; text-align: right; }
}
</style>
