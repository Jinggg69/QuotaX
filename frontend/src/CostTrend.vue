<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { percent, yuan, type AnalysisFilters, type CostDay } from './analysis'
import { formatPoints } from './quota'

const props = defineProps<{ trend: CostDay[]; filters: AnalysisFilters }>()
const metrics = [
  { key: 'estimatedCny', label: '估算费用', unit: '元' },
  { key: 'total', label: '调用数', unit: '笔' },
  { key: 'cacheHitPercent', label: '缓存命中率', unit: '%' },
] as const
const metric = ref<(typeof metrics)[number]>(metrics[0])
const selected = ref(props.trend.map(day => day.metrics.total > 0).lastIndexOf(true))
const current = computed(() => props.trend[selected.value])
const plot = ref<HTMLElement>()
const values = computed(() => props.trend.map(day => day.metrics[metric.value.key]))
const ceiling = computed(() => metric.value.key === 'cacheHitPercent' ? 100 : Math.max(...values.value.map(Number)))
const tickCount = Math.min(props.trend.length, 7)
const ticks = new Set(Array.from({ length: tickCount }, (_, index) =>
  Math.round(index * (props.trend.length - 1) / Math.max(1, tickCount - 1)),
))

// 坐标轴只用于标示量级，单日详情始终读取服务端原值。
function axis(fraction: number) {
  const value = ceiling.value * fraction
  return value.toLocaleString('zh-CN', { maximumSignificantDigits: 4 })
}

// 日期格兼作键盘按钮，明确区分无调用、无金额和零费用。
function label(day: CostDay) {
  const m = day.metrics
  if (!m.total) return day.date + ' 无调用'
  const value = metric.value.key === 'estimatedCny' ? yuan(m.estimatedCny)
    : metric.value.key === 'total' ? m.total + ' 笔' : percent(m.cacheHitPercent)
  return day.date + ' ' + metric.value.label + ' ' + (value === '—' ? '暂无数据' : value)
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
  <section class="trend" aria-label="每日趋势">
    <div class="trend-head">
      <h2>每日趋势 <small>单位（{{ metric.unit }}）</small></h2>
      <div class="switch" role="group" aria-label="趋势指标">
        <button v-for="option in metrics" :key="option.key" type="button"
          :aria-pressed="option.key === metric.key" @click="metric = option">{{ option.label }}</button>
      </div>
    </div>
    <div class="trend-body">
      <div class="chart">
        <div class="axis" aria-hidden="true">
          <span>{{ ceiling ? axis(1) : '' }}</span><span>{{ ceiling ? axis(.5) : '' }}</span><span>0</span>
        </div>
        <div ref="plot" class="plot">
          <div class="bars" :style="{ '--days': trend.length }">
            <button v-for="(day, index) in trend" :key="day.date" type="button"
              :title="label(day)" :aria-label="label(day)" :aria-pressed="selected === index"
              :tabindex="selected === index ? 0 : -1" @click="selectDay(index)"
              @keydown.left.prevent="selectDay(index - 1, true)" @keydown.right.prevent="selectDay(index + 1, true)">
              <span v-if="values[index] !== null" class="bar"
                :style="{ height: ceiling ? Number(values[index]) / ceiling * 100 + '%' : '0%' }" />
              <span v-else class="unavailable">{{ day.metrics.total ? '—' : '·' }}</span>
              <span v-if="ticks.has(index)" class="tick">{{ day.date.slice(5).replace('-', '/') }}</span>
            </button>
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
            <p><span>估算费用</span><b>{{ current.metrics.estimatedCny === null ? '暂无估算' : yuan(current.metrics.estimatedCny) }}</b></p>
            <p><span>调用数</span>{{ current.metrics.total }} 笔</p>
            <p><span>缓存命中率</span>{{ percent(current.metrics.cacheHitPercent) }}</p>
            <p><span>实扣点数</span>{{ formatPoints(current.metrics.chargedPoints) }} 点</p>
            <p v-if="current.metrics.missing || current.metrics.pending" class="exceptions">
              依据不足 {{ current.metrics.missing }} 笔 · 待核验 {{ current.metrics.pending }} 笔
            </p>
            <RouterLink class="quota-link" :to="{ path: '/model-costs', query: { date: current.date, appId: filters.appId, modelName: filters.modelName } }">
              查看当日明细 →
            </RouterLink>
          </template>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.trend { margin-block: 1.7rem; }
.trend-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: .65rem; margin-bottom: 1.2rem; }
h2 { margin: 0; }
small { color: var(--muted); font-weight: 400; margin-left: .35rem; }
.switch { display: flex; gap: .25rem; flex-wrap: wrap; }
.switch button { font-size: .84rem; padding: .35rem .65rem; color: var(--muted); background: transparent; }
.switch button:hover, .switch button[aria-pressed=true] { color: var(--text); background: var(--selected); }
.trend-body { display: grid; grid-template-columns: minmax(0, 1fr) minmax(14rem, 24%); gap: 2rem; }
.chart { display: flex; gap: .75rem; min-width: 0; font-size: .76rem; color: var(--muted); }
.axis { height: 12rem; display: flex; flex-direction: column; justify-content: space-between; text-align: right; padding-top: .2rem; }
.plot { position: relative; flex: 1; min-width: 0; overflow-x: auto; padding: .6rem 0 2rem; }
.bars { min-width: max(320px, calc(var(--days) * 7px)); height: 11rem; display: flex; border-block: 1px solid var(--line); background: linear-gradient(transparent calc(50% - .5px),var(--line) 50%, transparent calc(50% + .5px)); }
.bars button { flex: 1; min-width: 0; position: relative; background: transparent; border: 0; padding: 0; display: flex; align-items: end; justify-content: center; border-radius: 0; }
.bars button:hover { background: var(--hover); }
.bars button:focus-visible { outline-offset: -2px; }
.bar { background: #547980; width: min(66%, 3.3rem); min-height: 2px; border-radius: 2px 2px 0 0; }
.bars button[aria-pressed=true] .bar { background: var(--accent); }
.bars button[aria-pressed=true] { box-shadow: 0 2px var(--accent); }
.tick, .unavailable { color: var(--muted); }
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
  .bars { min-width: max(280px, calc(var(--days) * 22px)); }
  .detail { border-left: none; padding-left: 0; }
}
</style>
