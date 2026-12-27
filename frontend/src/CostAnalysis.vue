<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, errorMessage } from './api'
import { fetchAnalysis, percent, rateChange, recentDates, relativeChange, yuan, type CostMetrics, type AnalysisFilters, type CostAnalysis } from './analysis'
import { fetchPrices, money } from './cost'
import { formatPoints } from './quota'
import { useSelection } from './useSelection'
import CostTrend from './CostTrend.vue'
import ModelName from './ModelName.vue'
import { isDeepSeekModel } from './model'
import FilterBar from './FilterBar.vue'
import Hint from './Hint.vue'
import Icon from './Icon.vue'

const route = useRoute()
const router = useRouter()
const defaults = recentDates(7)
const periods = useSelection()
const filters = reactive<AnalysisFilters>({
  startDate: String(route.query.startDate || defaults.startDate),
  endDate: String(route.query.endDate || defaults.endDate),
  appId: String(route.query.appId || ''),
  modelName: String(route.query.modelName || ''),
})
const applied = ref({ ...filters })
const apps = ref<{ id: string; name: string }[]>([])
const names = computed(() => new Map(apps.value.map(app => [app.id, app.name])))
const models = ref<string[]>([])
const report = ref<CostAnalysis>()
const summary = computed(() => report.value?.summary)
// 大额费用和高用量的数字较长，减少每行指标数以保留完整读数。
const wideMetrics = computed(() => {
  const value = summary.value
  if (!value) return false
  return [value.inputTokens, value.outputTokens, value.chargedPoints, String(value.total), money(value.estimatedCny)]
    .some(amount => amount.length > 9)
})
const previous = ref<CostMetrics>()
const comparing = ref(false)
const affected = computed(() => report.value?.trend.filter(day => day.metrics.pending || day.metrics.missing) ?? [])
const comparison = computed(() => {
  const current = summary.value
  const prior = previous.value
  if (!current || !prior?.total) return
  return {
    amount: relativeChange(current.estimatedCny, prior.estimatedCny),
    calls: relativeChange(String(current.total), String(prior.total)),
    tokens: relativeChange(String(BigInt(current.inputTokens) + BigInt(current.outputTokens)),
      String(BigInt(prior.inputTokens) + BigInt(prior.outputTokens))),
    hitRate: rateChange(current.cacheHitPercent, prior.cacheHitPercent),
  }
})
const loading = ref(false)
const error = ref('')
const optionError = ref('')
let request: AbortController | undefined

// 按已应用条件查询前一个等长区间，独立处理失败和无可比数据的情形。
async function compare(filters: AnalysisFilters, days: number, signal: AbortSignal) {
  const start = Date.parse(filters.startDate)
  const startDate = new Date(start - days * 86400000).toISOString().slice(0, 10)
  if (startDate < '1970-01-01') return
  comparing.value = true
  try {
    const endDate = new Date(start - 86400000).toISOString().slice(0, 10)
    const prior = await fetchAnalysis({ ...filters, startDate, endDate }, signal)
    if (!signal.aborted) previous.value = prior.summary
  } catch {
    if (!signal.aborted) previous.value = undefined
  } finally {
    if (!signal.aborted) comparing.value = false
  }
}

// 校验首尾日期，清除旧报表，确保只有最后一次查询可以更新页面。
async function load() {
  request?.abort()
  const controller = new AbortController()
  request = controller
  error.value = ''
  report.value = undefined
  previous.value = undefined
  comparing.value = false
  loading.value = false
  const days = (Date.parse(filters.endDate) - Date.parse(filters.startDate)) / 86400000 + 1
  if (!Number.isInteger(days) || days < 1 || days > 90) {
    error.value = '请按先后顺序选择 1 至 90 天。'
    return
  }
  const query = { ...filters }
  loading.value = true
  try {
    const response = await fetchAnalysis(query, controller.signal)
    if (controller.signal.aborted) return
    applied.value = query
    report.value = response
    if (response.summary.total) void compare(query, days, controller.signal)
    await router.replace({ query })
  } catch (failure) {
    if (!controller.signal.aborted) error.value = errorMessage(failure)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

// 快捷日期保留当前应用和模型条件。
function chooseRange(days: number) {
  Object.assign(filters, recentDates(days))
  void load()
}

// 点击分组时从已展示的区间继续筛选，忽略尚未提交的表单编辑。
function narrow(field: 'appId' | 'modelName', key: string) {
  Object.assign(filters, applied.value, { [field]: key })
  void load()
}

// 恢复默认七天并取消应用和模型限制。
function reset() {
  filters.appId = ''
  filters.modelName = ''
  chooseRange(7)
}

// 标记输入框当前对应的快捷日期。
function isRange(days: number) {
  const recent = recentDates(days)
  return filters.startDate === recent.startDate && filters.endDate === recent.endDate
}

// 选项加载独立于指标查询，缺少名称时可使用应用编号核对。
async function loadOptions() {
  optionError.value = ''
  const [appResult, priceResult] = await Promise.allSettled([
    api<{ id: string; name: string }[]>('/apps'), fetchPrices(),
  ])
  if (appResult.status === 'fulfilled') apps.value = appResult.value
  if (priceResult.status === 'fulfilled') models.value = [...new Set(priceResult.value.map(p => p.modelName))]
  if (appResult.status === 'rejected' || priceResult.status === 'rejected') optionError.value = '部分筛选选项加载失败。'
}

// 进入页面时恢复上次查看明细前的筛选范围。
onMounted(() => {
  void loadOptions()
  void load()
})

// 离开仪表盘时停止未完成的统计请求。
onUnmounted(() => request?.abort())
</script>

<template>
  <header class="page-title panel-heading">
    <div class="heading-inline">
      <h1>成本分析</h1>
      <Hint text="DeepSeek 估算费用，最终以供应商账单为准。" />
    </div>
    <div ref="periods" class="segmented selection" role="group" aria-label="快捷日期">
      <button v-for="days in [7, 30, 90]" :key="days" type="button"
        :aria-pressed="isRange(days)" @click="chooseRange(days)">近 {{ days }} 天</button>
    </div>
  </header>
  <FilterBar>
    <template #summary>
      {{ names.get(applied.appId) || applied.appId || '全部应用' }}　<ModelName :name="applied.modelName || '全部模型'" />
    </template>
    <form class="filters" @submit.prevent="load">
      <label>开始日期（上海）<input type="date" v-model="filters.startDate" required min="1970-01-01" max="2038-12-31"></label>
      <label>结束日期<input type="date" v-model="filters.endDate" required min="1970-01-01" max="2038-12-31"></label>
      <label>应用
        <select v-model="filters.appId">
          <option value="">全部应用</option>
          <option v-if="filters.appId && !names.has(filters.appId)" :value="filters.appId">{{ filters.appId }}</option>
          <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
        </select>
      </label>
      <label>请求模型
        <select v-model="filters.modelName" :class="{ 'deepseek-select': isDeepSeekModel(filters.modelName) }">
          <option value="">全部模型</option>
          <option v-if="filters.modelName && !models.includes(filters.modelName)">{{ filters.modelName }}</option>
          <option v-for="name in models" :key="name">{{ name }}</option>
        </select>
      </label>
      <div class="ledger-actions">
        <button :disabled="loading">查询</button>
        <button type="button" class="secondary" @click="reset">重置</button>
      </div>
    </form>
  </FilterBar>
  <p v-if="optionError" class="error">{{ optionError }}<button class="quiet" @click="loadOptions">重试</button></p>
  <p v-if="loading" class="muted" role="status">正在统计调用成本…</p>
  <p v-else-if="error" class="error" role="alert">{{ error }} <button class="quiet" @click="load">重试</button></p>
  <div v-else-if="report && summary" class="analysis">
    <div v-if="!summary.total" class="empty panel" role="status">
      <h2>所选范围内没有 DeepSeek 调用</h2>
      <p class="muted">可更换日期或重置筛选条件。试算和本地模拟调用不计入成本。</p>
    </div>
    <template v-else>
      <dl class="overview metric-strip" :class="{ wide: wideMetrics }">
        <div>
          <dt><span class="label-inline">估算费用（元）<Hint text="汇总保留 2 位小数，悬停或查看明细可见完整精度。" /></span></dt>
          <dd :title="yuan(summary.estimatedCny)">{{ money(summary.estimatedCny) }}</dd>
          <small>已估算 {{ summary.estimated.toLocaleString('zh-CN') }} 笔</small>
          <small v-if="comparison" class="change">
            较上期 {{ comparison.amount }}
            <Hint text="上期为紧邻所选日期之前的等长区间，缺少可比值时显示“—”。" />
          </small>
          <small v-else-if="comparing" class="change">正在读取上期…</small>
        </div>
        <div>
          <dt>调用总数（笔）</dt><dd>{{ summary.total.toLocaleString('zh-CN') }}</dd>
          <small>实扣 {{ formatPoints(summary.chargedPoints) }} 点</small>
          <small v-if="comparison" class="change">较上期 {{ comparison.calls }}</small>
        </div>
        <div>
          <dt>已结算 Token</dt><dd>{{ formatPoints(BigInt(summary.inputTokens) + BigInt(summary.outputTokens)) }}</dd>
          <small>输入 {{ formatPoints(summary.inputTokens) }}，输出 {{ formatPoints(summary.outputTokens) }}</small>
          <small v-if="comparison" class="change">较上期 {{ comparison.tokens }}</small>
        </div>
        <div>
          <dt><span class="label-inline">缓存命中率<Hint text="只统计缓存拆分与输入量一致的已结算调用。" /></span></dt>
          <dd>{{ percent(summary.cacheHitPercent) }}</dd>
          <small>命中 {{ formatPoints(summary.cacheHitTokens) }} / 有效输入 {{ formatPoints(summary.cacheInputTokens) }}</small>
          <small v-if="comparison" class="change">较上期 {{ comparison.hitRate }}</small>
        </div>
      </dl>
      <details v-if="summary.missing || summary.pending" class="warning notice-bar">
        <summary><Icon name="alert" :size="16" /> {{ summary.missing }} 笔已结算调用缺少估算依据，{{ summary.pending }} 笔待核验，均未计入估算费用。<strong>查看异常日期</strong></summary>
        <div class="days">
          <RouterLink v-for="day in affected" :key="day.date" class="quota-link"
            :to="{ path: '/model-costs', query: { date: day.date, appId: applied.appId, modelName: applied.modelName } }">
            {{ day.date }}　依据不足 {{ day.metrics.missing }} 笔，待核验 {{ day.metrics.pending }} 笔
            <Icon name="right" :size="15" />
          </RouterLink>
        </div>
      </details>
      <CostTrend :trend="report.trend" :filters="applied" />
      <section class="panel breakdowns">
        <div v-for="dimension in (['applications', 'models'] as const)" :key="dimension" class="breakdown-col">
          <div class="panel-heading">
            <h2>{{ dimension === 'applications' ? '应用费用排行' : '模型费用占比' }}</h2>
            <small>{{ dimension === 'applications' ? '前 10 名，点击可筛选' : '按请求模型' }}</small>
          </div>
          <p v-if="!report[dimension].length" class="muted">暂无可估算的费用。</p>
          <ol v-else>
            <li v-for="(item, index) in report[dimension]" :key="item.key">
              <button class="group" type="button"
                @click="narrow(dimension === 'applications' ? 'appId' : 'modelName', item.key)">
                <span class="rank" v-if="dimension === 'applications'">{{ index + 1 }}</span>
                <span v-if="dimension === 'applications'" class="label">{{ names.get(item.key) || item.key }}</span>
                <ModelName v-else class="label" :name="item.key" />
                <span class="amount" :title="yuan(item.estimatedCny)">{{ money(item.estimatedCny) }}</span>
                <small>{{ item.estimated }} 笔</small>
                <span class="track" aria-hidden="true"><span :style="{ width: (item.sharePercent || '0') + '%' }" /></span>
                <span class="share">{{ percent(item.sharePercent) }}</span>
              </button>
            </li>
          </ol>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.page-title { align-items: center; margin-bottom: 1.15rem; }
.filters { display: grid; align-items: end; grid-template-columns: repeat(2,minmax(9rem,1fr)) repeat(2,minmax(0,1.25fr)) auto; gap: .75rem; font-size: .9rem; }
.filters label { min-width: 0; }
.analysis { font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.empty { margin-block: 1rem; padding-block: 2.25rem; }
.overview { display: grid; grid-template-columns: 1.15fr .85fr 1fr 1fr; margin: 0 0 var(--gap); }
.overview div { padding-inline: 1.35rem; min-width: 0; }
.overview div:first-child { padding-left: 0; }
.overview div + div { border-left: 1px solid var(--line); }
.overview div:last-child { padding-right: 0; }
.overview dt, small { font-size: .83rem; color: var(--muted); }
.overview dd { font-size: clamp(1.5rem, 2vw, 2rem); font-weight: 600; letter-spacing: -.02em; margin: .35rem 0 .25rem; line-height: 1.25; }
.overview small { display: block; }
.change { margin-top: .22rem; font-size: .78rem; }
.notice-bar { margin: 0 0 var(--gap); font-size: .85rem; background: var(--surface); border-left: 3px solid var(--warning-border); }
.notice-bar summary { cursor: pointer; }
.days { margin-top: .8rem; display: grid; gap: .55rem; max-height: 14rem; overflow-y: auto; }
.days a { width: fit-content; }

.breakdowns { display: grid; grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr); border-top: 1px solid var(--line-strong); margin-block: var(--gap); }
.breakdown-col { padding-block: var(--gap); min-width: 0; }
@media (min-width: 961px) {
  .breakdown-col:first-child { padding-right: var(--gap); }
  .breakdown-col:last-child { padding-left: var(--gap); }
}
.breakdown-col + .breakdown-col { border-left: 1px solid var(--line); }
h2 { margin: 0; }
ol { padding: 0; margin: 0; list-style: none; }
.group { display: grid; width: 100%; grid-template-columns: auto minmax(0, 1fr) auto; align-items: center; gap: .38rem .7rem; padding: .72rem .35rem; font-size: .9rem; color: var(--text); text-align: left; background: transparent; border: 0; border-bottom: 1px solid var(--line); border-radius: 0; }
li:last-child .group { border-bottom: 0; }
.group:hover { background: var(--hover); }
.rank { color: var(--subtle); font-size: .8rem; }
.label { font-weight: 500; }
.label:first-child { grid-column: 1 / 3; }
.amount, .share { grid-column: 3; text-align: right; }
.amount { font-weight: 600; }
.share { font-size: .79rem; color: var(--subtle); }
.track { height: 4px; background: var(--selected); border-radius: 0; }
.track span { display: block; height: 100%; background: var(--data); border-radius: 0; }

.overview.wide { grid-template-columns: repeat(2, minmax(0, 1fr)); row-gap: 1.25rem; }
.overview.wide div:nth-child(odd) { border-left: 0; padding-left: 0; }
@media (max-width: 760px) {
  .overview.wide { grid-template-columns: minmax(0, 1fr); }
  .overview.wide div { border-left: 0; padding-inline: 0; }
}
@media (max-width: 1160px) {
  .filters { grid-template-columns: repeat(3,minmax(0,1fr)); }
  .overview { grid-template-columns: repeat(2,minmax(0,1fr)); row-gap: 1.25rem; }
  .overview div:nth-child(odd) { border-left: 0; padding-left: 0; }
}
@media (max-width: 960px) {
  .breakdowns { grid-template-columns: minmax(0,1fr); }
  .breakdown-col + .breakdown-col { border-left: 0; border-top: 1px solid var(--line); }
  .filters { grid-template-columns: repeat(2,minmax(0,1fr)); }
}
@media (max-width: 500px) {
  .filters { font-size: .83rem; gap: .65rem; }
  .filters input, .filters select { padding-inline: var(--model-padding, .35rem) .35rem; font-size: .8rem; }
  .overview div { padding-inline: .7rem; }
  .overview div:nth-child(2) { padding-right: 0; }
  .overview dd { font-size: 1.25rem; }
  .overview small { font-size: .76rem; }
  .filters .ledger-actions { grid-column: 1 / -1; }
}
</style>
