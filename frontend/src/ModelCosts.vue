<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, useId } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from './api'
import { formatShanghaiTime, shanghaiToday } from './billing'
import { decimal, fetchCosts, fetchPrices, money, type CostReport, type ModelPrice } from './cost'
import CostAmount from './CostAmount.vue'
import CostBreakdown from './CostBreakdown.vue'
import FilterBar from './FilterBar.vue'
import Hint from './Hint.vue'
import CopyValue from './CopyValue.vue'
import Pager from './Pager.vue'
import { revealPage } from './pagination'
import ModelPrices from './ModelPrices.vue'
import ModelName from './ModelName.vue'
import { isDeepSeekModel } from './model'
import { formatPoints } from './quota'

const tab = ref<'report' | 'prices'>('report')
const { query } = useRoute()
const filters = reactive({
  date: String(query.date || shanghaiToday()),
  appId: String(query.appId || ''),
  modelName: String(query.modelName || ''),
})
const applied = ref({ ...filters })
const apps = ref<{ id: string; name: string }[]>([])
const appNames = computed(() => new Map(apps.value.map(app => [app.id, app.name])))
const prices = ref<ModelPrice[]>([])
const models = computed(() => [...new Set(prices.value.map(p => p.modelName))])
const page = ref(1)
const region = ref<HTMLElement>()
const report = ref<CostReport>()
const detailId = useId()
const expanded = ref<boolean[]>([])
const summary = computed(() => report.value?.summary)
const loading = ref(false)
const error = ref('')
const optionsError = ref('')
const priceError = ref('')

// 每次查询收起旧明细，翻页继续使用上次提交的筛选条件。
async function load(pageNumber?: number) {
  expanded.value = []
  if (pageNumber === undefined) applied.value = { ...filters }
  loading.value = true
  error.value = ''
  try {
    report.value = await fetchCosts(applied.value, pageNumber ?? 1)
    page.value = pageNumber ?? 1
  } catch (failure) {
    report.value = undefined
    error.value = errorMessage(failure)
  } finally { loading.value = false }
  if (pageNumber && report.value) {
    await nextTick()
    revealPage(region.value)
  }
}

// 发布后刷新价格版本与模型筛选项。
async function loadPrices() {
  priceError.value = ''
  try { prices.value = await fetchPrices() }
  catch (failure) { priceError.value = errorMessage(failure) }
}

// 分别加载成本、报价和应用，应用列表不可用时仍可查当日汇总。
onMounted(async () => {
  void load()
  void loadPrices()
  try { apps.value = await api<{ id: string; name: string }[]>('/apps') }
  catch (failure) { optionsError.value = errorMessage(failure) }
})
</script>

<template>
  <header class="page-title"><h1>模型成本</h1></header>
  <nav class="tab-bar" aria-label="模型成本视图">
    <button class="tab-btn" :aria-pressed="tab === 'report'" @click="tab = 'report'">每日成本</button>
    <button class="tab-btn" :aria-pressed="tab === 'prices'" @click="tab = 'prices'">价格版本</button>
  </nav>
  <p v-if="priceError" class="error" role="alert">价格加载失败。{{ priceError }} <button class="quiet" @click="loadPrices">重试</button></p>
  <section v-if="tab === 'report'" class="panel">
    <p v-if="optionsError" class="error">应用选项加载失败。{{ optionsError }}</p>
    <FilterBar>
      <template #summary>
        {{ [applied.date, appNames.get(applied.appId) || applied.appId].filter(Boolean).join(' · ') }}
        <template v-if="applied.modelName"> · <ModelName :name="applied.modelName" /></template>
      </template>
      <form class="usage-filters" @submit.prevent="load()">
        <label>调用日期（上海）<input v-model="filters.date" type="date" required :disabled="loading"></label>
        <label>应用
          <select v-model="filters.appId" :disabled="loading">
            <option value="">全部应用</option>
            <option v-if="filters.appId && !appNames.has(filters.appId)" :value="filters.appId">{{ filters.appId }}</option>
            <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
          </select>
        </label>
        <label>请求模型
          <select v-model="filters.modelName" :class="{ 'deepseek-select': isDeepSeekModel(filters.modelName) }" :disabled="loading">
            <option value="">全部模型</option>
            <option v-if="filters.modelName && !models.includes(filters.modelName)">{{ filters.modelName }}</option>
            <option v-for="model in models" :key="model">{{ model }}</option>
          </select>
        </label>
        <div class="ledger-actions"><button :disabled="loading">查询成本</button></div>
      </form>
    </FilterBar>
    <div aria-live="polite">
      <p v-if="loading" class="muted">正在查询成本…</p>
      <p v-else-if="error" class="error" role="alert">{{ error }}</p>
      <template v-else-if="report && summary">
        <div class="cost-total">
          <div><span class="label-inline">DeepSeek 估算费用（元）<Hint text="仅汇总已结算且计量完整的调用。" /></span><strong :title="summary.estimatedCny === null ? undefined : '¥' + decimal(summary.estimatedCny)">{{ summary.estimatedCny === null ? '—' : money(summary.estimatedCny) }}</strong></div>
          <div class="coverage">
            <p>{{ applied.date }} · {{ appNames.get(applied.appId) || applied.appId || '全部应用' }} · <ModelName :name="applied.modelName || '全部模型'" /></p>
            <p>共 {{ summary.total }} 笔　已估算 {{ summary.estimated }}　依据不足 {{ summary.missing }}　待核验 {{ summary.pending }}</p>
          </div>
        </div>
        <p v-if="!summary.total" class="empty muted">当天没有匹配的 DeepSeek 调用。可更换日期或应用，本地模拟调用不计入成本。</p>
        <template v-else>
          <div ref="region" class="table-wrap cost-table" tabindex="0" role="region" aria-label="模型成本明细">
            <table class="records">
              <thead><tr>
                <th>发起时间 / 请求号</th><th>应用 / 模型</th><th class="num">输入 / 输出（Token）</th>
                <th class="num">缓存命中 / 未命中</th><th class="num">实扣（点）</th><th class="num">估算费用（元）</th>
              </tr></thead>
              <tbody>
                <template v-for="(row, index) in report.records" :key="row.requestId">
                  <tr>
                    <td data-label="发起时间 / 请求号">
                      <div>{{ formatShanghaiTime(row.calledAt) }}<br><CopyValue :value="row.requestId" label="请求号" compact /></div>
                    </td>
                    <td data-label="应用 / 模型" class="ledger-reference">
                      <div>{{ appNames.get(row.appId) || row.appId }}<p class="muted"><ModelName :name="row.upstreamModel || row.modelName" /></p></div>
                    </td>
                    <td data-label="输入 / 输出（Token）" class="num">{{ row.inputTokens ?? '—' }} / {{ row.outputTokens ?? '—' }}</td>
                    <td data-label="缓存命中 / 未命中" class="num">{{ row.cacheHit ?? '—' }} / {{ row.cacheMiss ?? '—' }}</td>
                    <td data-label="实扣（点）" class="num">{{ row.chargedPoints === null ? '—' : formatPoints(row.chargedPoints) }}</td>
                    <td data-label="估算费用（元）" class="num">
                      <CostAmount v-model:open="expanded[index]" :cost="row" :controls="detailId + '-' + index" />
                    </td>
                  </tr>
                  <tr v-if="row.estimatedCny !== null" class="breakdown-row" :aria-hidden="!expanded[index]">
                    <td colspan="6">
                      <CostBreakdown :id="detailId + '-' + index" :cost="row" :open="!!expanded[index]" />
                    </td>
                  </tr>
                </template>
              </tbody>
            </table>
          </div>
          <Pager :page="page" :size="report.pageSize" :total="summary.total" @change="load" />
        </template>
      </template>
    </div>
  </section>
  <ModelPrices v-else :prices="prices" :models="models" @published="loadPrices" />
</template>

<style scoped>
.cost-total { display: flex; gap: 1rem 3rem; align-items: center; flex-wrap: wrap; margin: 1.65rem 0 .65rem; padding: 1rem 0; border-block: 1px solid var(--line); font-size: .88rem; color: var(--muted); }
.cost-total strong { display: block; margin-top: .35rem; font: 600 clamp(1.3rem, 3vw, 1.85rem) var(--mono); color: var(--text); overflow-wrap: anywhere; }
.coverage { overflow-wrap: anywhere; }
.coverage p + p { color: var(--text); margin-top: .45rem; }
.empty { margin: 2rem 0; }
.cost-table { margin-top: 1.25rem; font-size: .9rem; font-variant-numeric: tabular-nums; }
.cost-table td { vertical-align: top; }
.records .breakdown-row, .records .breakdown-row td { border: 0; padding: 0; }
.records .breakdown-row td::before { content: none; }
.breakdown-row .cost-breakdown { width: 100%; }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th:first-child { width: 22%; }
  th:nth-child(2), th:last-child { width: 19%; }
  th:nth-child(5) { width: 10%; }
  td { font-size: .84rem; }
}
</style>
