<script setup lang="ts">
import { computed, ref } from 'vue'
import { deliveryTotals, type DeliveryDay } from './messages'
import Hint from './Hint.vue'

const props = defineProps<{ trend: DeliveryDay[] }>()
const series = [
  { key: 'sent', label: '已送达' },
  { key: 'unfinished', label: '未完成' },
  { key: 'failed', label: '投递失败' },
] as const
const totals = computed(() => deliveryTotals(props.trend))
const maximum = computed(() => Math.max(...props.trend.map(day => day.sent + day.failed + day.unfinished)))
const selected = ref('')
const current = computed(() => props.trend.find(day => day.date === selected.value) ??
  [...props.trend].reverse().find(day => day.sent + day.failed + day.unfinished > 0))
const ticks = computed(() => new Set(Array.from({ length: 7 }, (_, i) => Math.round(i * (props.trend.length - 1) / 6))))

// 读屏与图下明细共用当天的三类结果。
function describe(day: DeliveryDay) {
  return series.map(item => item.label + ' ' + day[item.key].toLocaleString('zh-CN')).join('，')
}

// 焦点在柱间移动时同步更新所选日期，触屏可直接点选。
function move(event: KeyboardEvent, step: number) {
  const button = event.currentTarget as HTMLButtonElement
  const next = step < 0 ? button.previousElementSibling : button.nextElementSibling
  if (next instanceof HTMLButtonElement) next.focus()
}
</script>

<template>
  <div class="legend">
    <span v-for="item in series" :key="item.key">
      <i :class="item.key" />{{ item.label }} <strong>{{ totals[item.key].toLocaleString('zh-CN') }}</strong>
    </span>
    <span>成功率 <strong>{{ totals.rate }}</strong>
      <Hint label="成功率统计规则" text="已送达数除以已送达和投递失败的总数。未完成消息不参与计算，重试后按最新状态统计。" />
    </span>
  </div>
  <template v-if="current">
    <div class="chart">
      <div class="axis" aria-hidden="true"><span>{{ maximum.toLocaleString('zh-CN') }}</span><span>0</span></div>
      <div class="plot" role="group" aria-label="每日投递条数，可用左右方向键切换日期">
        <button v-for="(day, i) in trend" :key="day.date" :aria-label="day.date + ' ' + describe(day)"
          :aria-pressed="current.date === day.date" :tabindex="current.date === day.date ? 0 : -1"
          @focus="selected = day.date" @click="selected = day.date" @mouseenter="selected = day.date"
          @keydown.left.prevent="move($event, -1)" @keydown.right.prevent="move($event, 1)">
          <span v-for="item in series" :key="item.key" :class="item.key"
            :style="{ height: day[item.key] / maximum * 100 + '%' }" />
          <small v-if="ticks.has(i)" :class="{ secondaryTick: Math.round(i * 6 / (trend.length - 1)) % 2 }">
            {{ day.date.slice(5).replace('-', '/') }}
          </small>
        </button>
      </div>
    </div>
    <div class="detail">
      <select :value="current.date" aria-label="查看入队日期" @change="selected = ($event.target as HTMLSelectElement).value">
        <option v-for="day in trend" :key="day.date" :value="day.date">{{ day.date }}</option>
      </select>
      <span aria-live="polite">{{ describe(current) }}</span>
    </div>
  </template>
  <p v-else class="empty">近 {{ trend.length }} 天没有新消息入队。</p>
</template>

<style scoped>
.legend, .detail { display: flex; align-items: center; flex-wrap: wrap; gap: .6rem 1.25rem; font-size: .8125rem; }
.legend { color: var(--muted); }
.legend > span { display: inline-flex; align-items: center; gap: .35rem; }
strong { color: var(--text); font-size: .9375rem; }
i { width: .55rem; height: .55rem; border-radius: 2px; }
.sent { background: var(--data); }
.failed { background: var(--danger); }
.unfinished { background: var(--warning-border); }
.chart { display: flex; gap: .75rem; height: 12rem; margin: 1.6rem 0 2.8rem; }
.axis, small { color: var(--subtle); font-size: .75rem; }
.axis { display: flex; flex-direction: column; justify-content: space-between; align-items: end; margin-block: -.56rem; }
.plot { flex: 1; min-width: 0; display: flex; border-block: 1px solid var(--line); }
button { flex: 1; min-width: 0; position: relative; background: transparent; border: 0; border-radius: 0;
  padding: 0; gap: 0; flex-direction: column-reverse; justify-content: flex-start; }
button[aria-pressed=true] { background: var(--hover); }
button:focus-visible { outline-offset: -2px; }
button span { width: min(58%, 2.5rem); }
small { position: absolute; top: calc(100% + .45rem); font-weight: 400; white-space: nowrap; }
button:first-child small { left: max(0px, 50% - 1rem); }
button:last-child small { right: max(0px, 50% - 1rem); }
select { width: auto; height: 2.1rem; padding-block: .25rem; font-size: .8125rem; }
@media (max-width: 540px) {
  .chart { height: 9rem; }
  .legend { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .secondaryTick { display: none; }
}
</style>
