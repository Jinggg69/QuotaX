<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { percent, yuan, type AnalysisFilters, type CostDay } from './analysis'
import { money } from './cost'
import { formatPoints } from './quota'
import { useSelection } from './useSelection'

const props = defineProps<{ trend: CostDay[]; filters: AnalysisFilters }>()
const metrics = [
  { key: 'estimatedCny', label: '估算费用', unit: '元' },
  { key: 'total', label: '调用数', unit: '笔' },
  { key: 'cacheHitPercent', label: '缓存命中率', unit: '%' },
] as const
const metric = ref<(typeof metrics)[number]>(metrics[0])
const indicators = useSelection()
const selected = ref(Math.max(0, props.trend.map(day => day.metrics.total > 0).lastIndexOf(true)))
const current = computed(() => props.trend[selected.value])
const plot = ref<HTMLElement>()
const hovered = ref<number>()
const pointer = ref(0)
const values = computed(() => props.trend.map(day => day.metrics[metric.value.key]))
const ceiling = computed(() => metric.value.key === 'cacheHitPercent' ? 100 : Math.max(...values.value.map(Number)))
const tickCount = Math.min(props.trend.length, 7)
const ticks = new Set(Array.from({ length: tickCount }, (_, index) =>
  Math.round(index * (props.trend.length - 1) / Math.max(1, tickCount - 1)),
))

// 坐标轴只标示上限量级，金额刻度保留两位小数。
function axis(fraction: number) {
  const value = ceiling.value * fraction
  if (metric.value.key === 'estimatedCny') return value === 0 ? '¥0' : money(value.toFixed(4))
  return value.toLocaleString('zh-CN', { maximumSignificantDigits: 4 })
}

// 日期格兼作键盘按钮，明确区分无调用、无金额和零费用。
function label(day: CostDay) {
  const m = day.metrics
  if (!m.total) return day.date + ' 无调用'
  const value = metric.value.key === 'estimatedCny' ? money(m.estimatedCny)
    : metric.value.key === 'total' ? m.total + ' 笔' : percent(m.cacheHitPercent)
  return day.date + ' ' + metric.value.label + ' ' + (value === '—' ? '暂无数据' : value)
}

// 将提示限制在图表可视范围内，避免首尾日期的内容被裁切。
function preview(event: Event, index: number) {
  if (!plot.value) return
  const host = plot.value.getBoundingClientRect()
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  pointer.value = Math.max(0, Math.min(host.width - 172, rect.left + rect.width / 2 - host.left - 86))
  hovered.value = index
}

// 横向空间不足时只滚动图表内部，使选中的日期保持可见。
function reveal(index: number) {
  const host = plot.value
  if (!host) return
  const button = host.querySelectorAll('button')[index]
  if (!button) return
  const left = button.offsetLeft
  const right = left + button.offsetWidth
  if (left < host.scrollLeft) host.scrollLeft = left
  if (right > host.scrollLeft + host.clientWidth) host.scrollLeft = right - host.clientWidth
}

// 通过日期选择器或左右方向键查看每天的指标。
async function selectDay(index: number, focus = false) {
  selected.value = Math.min(props.trend.length - 1, Math.max(0, index))
  await nextTick()
  reveal(selected.value)
  if (focus) plot.value?.querySelectorAll('button')[selected.value]?.focus({ preventScroll: true })
}

// 默认显示区间内最后一个有调用的日期。
onMounted(() => reveal(selected.value))
</script>

<template>
  <section class="panel trend" aria-label="每日趋势">
    <div class="trend-head">
      <h2>每日趋势 <small>单位（{{ metric.unit }}）</small></h2>
      <div ref="indicators" class="segmented selection" role="group" aria-label="趋势指标">
        <button v-for="option in metrics" :key="option.key" type="button"
          :aria-pressed="option.key === metric.key" @click="metric = option">{{ option.label }}</button>
      </div>
    </div>
    <div class="trend-body">
      <div class="chart">
        <div class="axis" aria-hidden="true">
          <span>{{ ceiling ? axis(1) : '' }}</span><span>{{ metric.key === 'estimatedCny' ? '¥0' : '0' }}</span>
        </div>
        <div class="plot-frame" @mouseleave="hovered = undefined">
          <div ref="plot" class="plot" @scroll="hovered = undefined">
            <div class="bars" :style="{ '--days': trend.length }">
              <button v-for="(day, index) in trend" :key="day.date" type="button"
                @mouseenter="preview($event, index)" @focus="preview($event, index)" @blur="hovered = undefined"
                @keydown.esc="hovered = undefined" :aria-label="label(day)" :aria-pressed="selected === index"
                :tabindex="selected === index ? 0 : -1" @click="selectDay(index)"
                @keydown.left.prevent="selectDay(index - 1, true)" @keydown.right.prevent="selectDay(index + 1, true)">
                <span v-if="values[index] !== null" class="bar"
                  :style="{ height: ceiling ? Number(values[index]) / ceiling * 100 + '%' : '0%' }" />
                <span v-else class="unavailable">{{ day.metrics.total ? '—' : '·' }}</span>
                <span v-if="ticks.has(index)" class="tick">{{ day.date.slice(5).replace('-', '/') }}</span>
              </button>
            </div>
          </div>
          <div v-if="hovered !== undefined" aria-hidden="true" class="tip" :style="{ left: pointer + 'px' }">
            {{ label(trend[hovered]) }}
          </div>
        </div>
      </div>
      <div class="detail">
        <select aria-label="查看日期" :value="selected" @change="selectDay(Number(($event.target as HTMLSelectElement).value))">
          <option v-for="(day, index) in trend" :key="day.date" :value="index">{{ day.date }}</option>
        </select>
        <div aria-live="polite">
          <p v-if="!current.metrics.total" class="muted">当天无调用</p>
          <template v-else>
            <p>
              <span>估算费用</span>
              <b :title="yuan(current.metrics.estimatedCny)">{{ current.metrics.estimatedCny === null ? '暂无估算' : money(current.metrics.estimatedCny) }}</b>
            </p>
            <p><span>调用数</span>{{ current.metrics.total }} 笔</p>
            <p><span>缓存命中率</span>{{ percent(current.metrics.cacheHitPercent) }}</p>
            <p><span>实扣点数</span>{{ formatPoints(current.metrics.chargedPoints) }} 点</p>
            <p v-if="current.metrics.missing || current.metrics.pending" class="exceptions">
              依据不足 {{ current.metrics.missing }} 笔，待核验 {{ current.metrics.pending }} 笔
            </p>
            <RouterLink class="quota-link" :to="{ path: '/model-costs', query: { date: current.date, appId: filters.appId, modelName: filters.modelName } }">
              查看当日明细
            </RouterLink>
          </template>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.trend-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: .65rem; margin-bottom: 1.2rem; }
h2 { margin: 0; }
small { color: var(--muted); font-weight: 400; margin-left: .35rem; }
.trend-body { display: grid; grid-template-columns: minmax(0, 1fr) minmax(14rem, 24%); gap: 1.5rem; }
.chart { display: flex; gap: .8rem; min-width: 0; font-size: .76rem; color: var(--subtle); }
.axis { height: 11.7rem; display: flex; flex-direction: column; justify-content: space-between; text-align: right; padding-top: .2rem; }
.plot-frame { position: relative; min-width: 0; flex: 1; }
.tip { width: min(172px, 100%); background: var(--primary); color: white; padding: .52rem .75rem; border-radius: 6px; position: absolute; top: -.75rem; pointer-events: none; font-size: .8rem; z-index: 2; }
.plot { position: relative; min-width: 0; overflow-x: auto; padding: .6rem 0 2rem; }
.bars { min-width: calc(var(--days) * 6px); height: 11rem; display: flex; border-top: 1px dashed var(--line); border-bottom: 1px solid var(--line-strong); }
.bars button { flex: 1; min-width: 0; position: relative; background: transparent; border: 0; padding: 0; display: flex; align-items: end; justify-content: center; border-radius: 0; }
.bars button:hover { background: var(--hover); }
.bars button:focus-visible { outline-offset: -2px; }
.bar { background: var(--data-muted); width: min(56%, 2.5rem); min-height: 2px; border-radius: 3px 3px 0 0; transition: height .2s ease-out, background-color .12s; }
.bars button[aria-pressed=true] .bar { background: var(--selection-text); }
.bars button[aria-pressed=true] .tick { color: var(--text); font-weight: 600; }
.tick, .unavailable { color: var(--subtle); }
.tick { position: absolute; text-align: center; width: 2.7rem; top: calc(100% + .45rem); font-size: .75rem; white-space: nowrap; }
button:first-child .tick { left: max(0px, calc(50% - 1.35rem)); }
button:last-child .tick { right: max(0px, calc(50% - 1.35rem)); }
button:only-child .tick { left: auto; right: auto; }
.exceptions { color: var(--warning); font-size: .8rem; }
.unavailable { margin-bottom: .2rem; }
.detail { border-left: 1px solid var(--line); padding-left: 1.4rem; font-size: .87rem; min-width: 0; }
.detail select { padding: .35rem .5rem; margin-bottom: .45rem; }
.detail p { display: flex; gap: .5rem; justify-content: space-between; flex-wrap: wrap; margin-block: .38rem; overflow-wrap: anywhere; }
.detail span { color: var(--muted); }
.detail a { display: inline-block; margin-top: .3rem; }
@media (max-width: 960px) {
  .trend-body { grid-template-columns: minmax(0,1fr); gap: .6rem; }
  .bars { min-width: calc(var(--days) * 20px); }
  .detail { border-left: none; padding-left: 0; }
}
@media (max-width: 540px) {
  .bars button:nth-child(even):not(:last-child) .tick { display: none; }
  .segmented button { padding-inline: .52rem; }
}
</style>
