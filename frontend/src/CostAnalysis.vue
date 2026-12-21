<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, errorMessage } from './api'
import { fetchAnalysis, percent, recentDates, yuan, type AnalysisFilters, type CostAnalysis } from './analysis'
import { fetchPrices } from './cost'
import { formatPoints } from './quota'
import CostTrend from './CostTrend.vue'

const route = useRoute()
const router = useRouter()
const defaults = recentDates(7)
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
const loading = ref(false)
const error = ref('')
const optionError = ref('')
let request: AbortController | undefined

// 校验首尾日期，清除旧报表，确保只有最后一次查询可以更新页面。
async function load() {
  request?.abort()
  const controller = new AbortController()
  request = controller
  error.value = ''
  report.value = undefined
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
    <h1>成本分析</h1>
    <div class="ranges" role="group" aria-label="快捷日期">
      <button v-for="days in [7, 30, 90]" :key="days" type="button" class="quiet"
        :aria-pressed="isRange(days)" @click="chooseRange(days)">近 {{ days }} 天</button>
    </div>
  </header>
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
      <select v-model="filters.modelName">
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
  <p v-if="optionError" class="error">{{ optionError }}<button class="quiet" @click="loadOptions">重试</button></p>
  <p v-if="loading" class="muted" role="status">正在统计调用成本…</p>
  <p v-else-if="error" class="error" role="alert">{{ error }} <button class="quiet" @click="load">重试</button></p>
  <div v-else-if="report && summary" class="analysis">
    <div class="context">
      <span>{{ applied.startDate }} 至 {{ applied.endDate }} · {{ names.get(applied.appId) || applied.appId || '全部应用' }} · {{ applied.modelName || '全部模型' }}</span>
      <span>DeepSeek 估算费用，最终以供应商账单为准。</span>
    </div>
    <div v-if="!summary.total" class="empty" role="status">
      <h2>所选范围内没有 DeepSeek 调用</h2>
      <p class="muted">可更换日期或重置筛选条件。试算和本地模拟调用不计入成本。</p>
    </div>
    <template v-else>
      <dl class="overview">
        <div>
          <dt>估算费用（元）</dt><dd>{{ yuan(summary.estimatedCny) }}</dd>
          <small>已估算 {{ summary.estimated }} 笔</small>
        </div>
        <div>
          <dt>调用总数（笔）</dt><dd>{{ summary.total.toLocaleString('zh-CN') }}</dd>
          <small>实扣 {{ formatPoints(summary.chargedPoints) }} 点</small>
        </div>
        <div>
          <dt>已结算 Token</dt><dd>{{ formatPoints(BigInt(summary.inputTokens) + BigInt(summary.outputTokens)) }}</dd>
          <small>输入 {{ formatPoints(summary.inputTokens) }} · 输出 {{ formatPoints(summary.outputTokens) }}</small>
        </div>
        <div>
          <dt>缓存命中率</dt><dd>{{ percent(summary.cacheHitPercent) }}</dd>
          <small>命中 {{ formatPoints(summary.cacheHitTokens) }} / 有效输入 {{ formatPoints(summary.cacheInputTokens) }}</small>
        </div>
      </dl>
      <p v-if="summary.missing || summary.pending" class="notice">
        {{ summary.missing }} 笔已结算调用缺少估算依据，{{ summary.pending }} 笔待核验。以上调用未计入估算费用。
      </p>
      <CostTrend :trend="report.trend" :filters="applied" />
      <div class="breakdowns">
        <section v-for="dimension in (['applications', 'models'] as const)" :key="dimension">
          <div class="panel-heading">
            <h2>{{ dimension === 'applications' ? '应用费用排行' : '模型费用占比' }}</h2>
            <small>{{ dimension === 'applications' ? '前 10 名' : '按请求模型' }}</small>
          </div>
          <p v-if="!report[dimension].length" class="muted">暂无可估算的费用。</p>
          <ol v-else>
            <li v-for="(item, index) in report[dimension]" :key="item.key">
              <button class="group" type="button"
                @click="narrow(dimension === 'applications' ? 'appId' : 'modelName', item.key)">
                <span class="rank" v-if="dimension === 'applications'">{{ index + 1 }}</span>
                <span class="label">{{ dimension === 'applications' ? names.get(item.key) || item.key : item.key }}</span>
                <span class="amount">{{ yuan(item.estimatedCny) }}</span>
                <small>{{ item.estimated }} 笔</small>
                <span class="track" aria-hidden="true"><span :style="{ width: (item.sharePercent || '0') + '%' }" /></span>
                <span class="share">{{ percent(item.sharePercent) }}</span>
              </button>
            </li>
          </ol>
        </section>
      </div>
      <p class="muted field-hint">点击应用或模型可继续筛选。占比按所选范围的全部估算费用计算。缓存命中率只统计缓存拆分与输入量一致的已结算调用。</p>
    </template>
  </div>
</template>

<style scoped>
.page-title { align-items: center; margin-bottom: 1.25rem; }
.ranges { display: flex; flex-wrap: wrap; gap: .4rem; }
.ranges button[aria-pressed=true] { background: var(--primary); color: white; border-color: var(--primary); }
.filters { display: grid; align-items: end; grid-template-columns: repeat(2,minmax(9rem,1fr)) repeat(2,minmax(0,1.25fr)) auto; gap: .75rem; font-size: .9rem; margin-bottom: 1.4rem; }
.filters label { min-width: 0; }
.analysis { font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.context { display: flex; flex-wrap: wrap; justify-content: space-between; gap: .4rem; color: var(--muted); font-size: .83rem; }
.empty { margin-block: 1rem; padding-block: 2.25rem; border-top: 1px solid var(--line); }
.overview { display: grid; grid-template-columns: 1.15fr .85fr 1fr 1fr; padding-block: 1rem; margin: .85rem 0; border-block: 1px solid var(--line); }
.overview div { padding-inline: 1.3rem; min-width: 0; }
.overview div:first-child { padding-left: 0; }
.overview div + div { border-left: 1px solid var(--line); }
.overview div:last-child { padding-right: 0; }
.overview dt, small { font-size: .83rem; color: var(--muted); }
.overview dd { font-size: clamp(1.25rem, 1.75vw, 1.65rem); font-weight: 600; margin: .4rem 0; line-height: 1.3; }
.notice { color: var(--warning); font-size: .85rem; }
.breakdowns { display: grid; grid-template-columns: 1.2fr 1fr; gap: 2.5rem; border-top: 1px solid var(--line); padding-block: 1.35rem; }
h2 { margin: 0; }
ol { padding: 0; margin: 0; list-style: none; }
.group { display: grid; width: 100%; grid-template-columns: auto 1fr auto; align-items: center; gap: .4rem .75rem; padding: .75rem .35rem; font-size: .92rem; color: var(--text); text-align: left; background: transparent; border: 0; border-bottom: 1px solid var(--line); border-radius: 0; }
.group:hover { background: var(--hover); }
.rank { color: var(--muted); font-family: var(--mono); }
.label { font-weight: 600; }
.label:first-child { grid-column: 1 / 3; }
.amount, .share { grid-column: 3; text-align: right; }
.share { font-size: .82rem; color: var(--muted); }
.track { height: .42rem; background: var(--selected); }
.track span { display: block; height: 100%; background: #547980; }
section:last-child .track span { background: var(--accent); }
@media (max-width: 1160px) {
  .filters { grid-template-columns: repeat(3,minmax(0,1fr)); }
  .overview { grid-template-columns: repeat(2,minmax(0,1fr)); row-gap: 1.25rem; }
  .overview div:nth-child(odd) { border-left: 0; padding-left: 0; }
}
@media (max-width: 960px) {
  .breakdowns { grid-template-columns: minmax(0,1fr); gap: 1.7rem; }
  .filters { grid-template-columns: repeat(2,minmax(0,1fr)); }
}
@media (max-width: 500px) {
  .filters { font-size: .83rem; gap: .65rem; }
  .filters input, .filters select { padding-inline: .35rem; }
  .overview div { padding-inline: .7rem; }
  .overview dd { font-size: 1.1rem; }
  .overview small { font-size: .76rem; }
  .filters .ledger-actions { grid-column: 1 / -1; }
}
</style>
