<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatPoints } from './quota'

const props = defineProps<{ days: { date: string; points: bigint }[] }>()
const active = ref<number>()
const tabStop = ref(0)

// 图表只占一个制表位，左右方向键逐日查看并可回车打开当天流水。
function move(event: KeyboardEvent, index: number) {
  const links = (event.currentTarget as HTMLElement).parentElement?.querySelectorAll('a')
  links?.[index]?.focus({ preventScroll: true })
}
const scale = computed(() => {
  const peak = Math.max(1, ...props.days.map(day => Number(day.points)))
  const step = 10 ** Math.floor(Math.log10(peak / 4))
  return Math.ceil(peak / (4 * step)) * step * 4
})
const coordinates = computed(() => props.days.map((day, index) => ({
  x: index / Math.max(1, props.days.length - 1) * 100,
  y: 100 - Number(day.points) / scale.value * 100,
})))
const line = computed(() => coordinates.value.map(point => point.x + ',' + point.y).join(' '))
const lastIndex = computed(() => props.days.length - 1)
const ticks = computed(() => Array.from({ length: Math.min(7, props.days.length) }, (_, i) =>
  Math.round(i * lastIndex.value / Math.max(1, Math.min(7, props.days.length) - 1)),
))

// 仅缩写坐标轴刻度，悬浮和读屏仍提供精确的原始点数。
function tick(value: number) {
  return value.toLocaleString('zh-CN', { notation: value >= 10000 ? 'compact' : 'standard', maximumFractionDigits: 2 })
}
</script>

<template>
  <div class="chart" @mouseleave="active = undefined">
    <div class="axis" aria-hidden="true"><span>{{ tick(scale) }}</span><span>0</span></div>
    <div class="plot">
      <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
        <path d="M0 0h100" stroke="var(--line)" stroke-dasharray="3 3" vector-effect="non-scaling-stroke" />
        <path d="M0 100h100" stroke="var(--line-strong)" vector-effect="non-scaling-stroke" />
        <polyline :points="line" stroke="currentColor" stroke-width="1.85" stroke-linejoin="round"
          stroke-linecap="round" fill="none" vector-effect="non-scaling-stroke" />
      </svg>
      <span v-if="days.length" class="end-label" :style="{ top: coordinates[lastIndex].y + '%' }" aria-hidden="true">
        {{ formatPoints(days[lastIndex].points) }}
      </span>
      <span v-for="i in ticks" :key="i" class="date" :style="{ left: coordinates[i].x + '%' }">{{ days[i].date.slice(5).replace('-', '/') }}</span>
      <RouterLink v-for="(day, i) in days" :key="day.date" class="day"
        :to="{ path: '/usage', query: { date: day.date } }"
        :style="{ left: coordinates[i].x + '%', width: (i === 0 || i === lastIndex ? 50 : 100) / Math.max(1, lastIndex) + '%' }"
        :aria-label="day.date + ' 实扣 ' + formatPoints(day.points) + ' 点，查看入账流水'"
        :tabindex="tabStop === i ? 0 : -1" @keydown.left.prevent="move($event, i - 1)" @keydown.right.prevent="move($event, i + 1)"
        @mouseenter="active = i" @focus="active = i; tabStop = i" @blur="active = undefined" @keydown.esc="active = undefined">
        <i v-if="active === i || i === lastIndex" :style="{ top: coordinates[i].y + '%' }" />
        <span v-if="active === i" class="tip" :class="{ left: coordinates[i].x > 50 }">
          {{ day.date }}<b>{{ formatPoints(day.points) }} 点</b>
        </span>
      </RouterLink>
    </div>
  </div>
</template>

<style scoped>
.chart { display: flex; height: 11.25rem; gap: 1rem; color: var(--subtle); font-size: .76rem; margin: 1.45rem 3.8rem 2rem 0; }
.axis { display: flex; flex-direction: column; justify-content: space-between; text-align: right; margin-block: -.5rem; }
.plot { flex: 1; position: relative; color: var(--data); }
svg { width: 100%; height: 100%; overflow: visible; animation: reveal .22s ease-out; }
@keyframes reveal { from { opacity: .3; } }
.end-label { position: absolute; left: calc(100% + 9px); transform: translateY(-50%); font-size: .8rem; font-weight: 600; color: var(--data); white-space: nowrap; }
.day { position: absolute; top: 0; bottom: 0; transform: translateX(-50%); }
.day:first-of-type { transform: none; --position: 0%; }
.day:last-of-type { transform: translateX(-100%); --position: 100%; }
.day:is(:hover,:focus-visible) { color: var(--data); z-index: 1; }
.day:is(:hover,:focus-visible)::before { content: ''; position: absolute; left: var(--position, 50%); height: 100%; border-left: 1px dashed currentColor; }
i { position: absolute; left: var(--position, 50%); width: 7px; height: 7px; border-radius: 50%; background: var(--data); box-shadow: 0 0 0 3px var(--data-soft); transform: translate(-50%, -50%); }
.date { position: absolute; top: calc(100% + .65rem); color: var(--subtle); transform: translateX(-50%); }
.date:first-of-type { transform: none; }
.date:last-of-type { transform: translateX(-100%); }
.tip { position: absolute; left: calc(var(--position, 50%) + 9px); top: 0; padding: .5rem .75rem; color: white; background: var(--primary); border-radius: 6px; width: max-content; max-width: 10rem; pointer-events: none; z-index: 2; }
.tip.left { left: auto; right: calc(100% - var(--position, 50%) + 9px); }
.tip b { display: block; margin-top: .2rem; font-size: .85rem; }
@media (max-width: 520px) {
  .chart { height: 9rem; margin-right: 3.1rem; }
  .date:nth-of-type(even) { display: none; }
}
</style>
