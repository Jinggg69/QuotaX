<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { percent, yuan } from './analysis'
import { errorMessage } from './api'
import {
  executionCsv, executionDates, executionState, fetchExecution, overBudget, rangeError,
  type Basis, type ExecutionReport, type Period,
} from './budgetExecution'
import Overlay from './Overlay.vue'
import { useSelection } from './useSelection'

const props = defineProps<{ appId: string; appName: string; date: string; today: string }>()
const emit = defineEmits<{ close: []; day: [date: string] }>()
const periods = { week: '近 7 天', month: '近 30 天', current: '本月', previous: '上月' }
const selection = useSelection()
const dates = ref(executionDates('week', props.date))
const basis = ref<Basis>('estimated')
const report = ref<ExecutionReport>()
const loading = ref(false)
const error = ref('')
const onlyOver = ref(false)
const summary = computed(() => report.value?.[basis.value])
const dirty = computed(() => report.value?.startDate !== dates.value.startDate || report.value?.endDate !== dates.value.endDate)
const rows = computed(() => report.value?.days.filter(day => !onlyOver.value || overBudget(day, basis.value)) ?? [])
const partial = computed(() => report.value?.days.filter(day => day.missingCount || day.pendingCount).length ?? 0)
let request: AbortController | undefined

// 日期变更重新查询，费用依据和超支筛选只切换当前快照中的可见行。
async function load() {
  request?.abort()
  error.value = rangeError(dates.value, props.today)
  loading.value = false
  if (error.value) return
  request = new AbortController()
  const { signal } = request
  loading.value = true
  try {
    const result = await fetchExecution(dates.value, props.appId, signal)
    if (signal.aborted) return
    report.value = result
  } catch (failure) {
    if (!signal.aborted) error.value = errorMessage(failure)
  } finally { if (!signal.aborted) loading.value = false }
}

// 快捷范围按上海今天计算，并立即应用。
function choose(period: Period) {
  dates.value = executionDates(period, props.today)
  void load()
}

// 自定义日期与快捷区间恰好重合时同步选中状态。
function matches(period: Period) {
  const range = executionDates(period, props.today)
  return range.startDate === dates.value.startDate && range.endDate === dates.value.endDate
}

// 仅导出已查询范围内的可见记录，文件名标明费用依据和日期。
function download() {
  const current = report.value
  if (!current || dirty.value || !rows.value.length || loading.value || error.value) return
  const data = executionCsv(rows.value, basis.value, props.appId, props.appName)
  const url = URL.createObjectURL(new Blob([data], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `budget-${props.appId || 'shared'}-${basis.value}-${current.startDate}-${current.endDate}${onlyOver.value ? '-over' : ''}.csv`
  link.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

// 默认查看截止所选日期的七天。
onMounted(load)
// 离开报表时取消进行中的查询。
onBeforeUnmount(() => request?.abort())
</script>

<template>
  <Overlay title="预算执行报表" kind="wide" @close="emit('close')">
    <div class="panel-heading">
      <h2>{{ appId ? appName : '共享预算' }}</h2>
      <div ref="selection" class="selection segmented" role="group" aria-label="快捷账期">
        <button v-for="(label, period) in periods" :key="period" :aria-pressed="matches(period)"
          @click="choose(period)">{{ label }}</button>
      </div>
    </div>
    <form class="filters" @submit.prevent="load">
      <label>开始日期（上海）<input type="date" v-model="dates.startDate" required min="1970-01-01" :max="today"></label>
      <label>结束日期<input type="date" v-model="dates.endDate" required min="1970-01-01" :max="today"></label>
      <label>费用依据
        <select v-model="basis" :disabled="!!appId">
          <option value="estimated">本地估算</option>
          <option v-if="!appId" value="confirmed">供应商确认</option>
        </select>
      </label>
      <button :disabled="loading">查询</button>
    </form>
    <p v-if="error" role="alert" class="error">{{ error }} <button class="quiet" @click="load">重试</button></p>
    <p v-else-if="loading" role="status" class="muted">正在查询预算执行情况…</p>
    <p v-else-if="dirty" role="status" class="muted">日期已修改，点击「查询」更新报表。</p>
    <template v-else-if="report && summary">
      <div class="coverage">
        <span>共 {{ report.days.length }} 天，启用预算 {{ report.enabledDays }} 天</span>
        <span>计划预算 <strong>{{ yuan(report.plannedCny) }}</strong></span>
      </div>
      <dl class="metric-strip totals">
        <div>
          <dt>{{ basis === 'estimated' ? '估算费用' : '确认费用' }}</dt>
          <dd>{{ yuan(summary.amountCny) }}</dd>
          <small>已比较 {{ summary.comparedDays }} 天</small>
        </div>
        <div>
          <dt>对应预算</dt>
          <dd>{{ yuan(summary.budgetCny) }}</dd>
          <small>使用率 {{ percent(summary.usedPercent) }}</small>
        </div>
        <div>
          <dt>累计超支</dt>
          <dd :class="{ excess: summary.overBudgetDays }">{{ yuan(summary.overBudgetCny) }}</dd>
          <small>超支 {{ summary.overBudgetDays }} 天</small>
        </div>
      </dl>
      <p class="muted field-hint">只比较启用预算且有费用金额的日期。累计超支按天相加，不扣除其他日期的节余。</p>
      <p v-if="basis === 'estimated' && partial" class="warning">
        有 {{ partial }} 天存在依据不足或待核验的调用，这些调用未计入估算。
      </p>
      <div class="panel-heading details">
        <h2>每日明细 <span class="muted">{{ rows.length }} 天</span></h2>
        <div class="ledger-actions">
          <label class="toggle"><input type="checkbox" v-model="onlyOver">仅看超支</label>
          <button class="secondary" :disabled="!rows.length" @click="download">导出 CSV</button>
        </div>
      </div>
      <p v-if="!rows.length" role="status" class="empty">所选账期内没有已知超支记录。</p>
      <div v-else class="table-wrap" role="region" aria-label="每日预算执行明细" tabindex="0">
        <table class="records">
          <thead><tr>
            <th>费用日期</th><th class="num">日预算</th><th class="num">{{ basis === 'estimated' ? '估算费用' : '确认费用' }}</th>
            <th class="num">使用率</th><th class="num">超支金额</th><th>状态</th>
          </tr></thead>
          <tbody>
            <tr v-for="day in rows" :key="day.date">
              <td data-label="费用日期"><button class="link-button" @click="emit('day', day.date)">{{ day.date }}</button></td>
              <td data-label="日预算" class="num"><div>{{ yuan(day.budget?.dailyCny ?? null) }}
                <small v-if="day.budget">V{{ day.budget.version }} · 提醒 {{ day.budget.warningPercent }}%</small>
              </div></td>
              <td data-label="费用" class="num">
                <div>{{ yuan(day[basis].amountCny) }}
                  <small v-if="basis === 'estimated' && (day.missingCount || day.pendingCount)" class="caution">用量不完整</small>
                  <small v-if="basis === 'confirmed' && day.billVersion">账单 V{{ day.billVersion }}</small>
                </div>
              </td>
              <td data-label="使用率" class="num">{{ percent(day[basis].usedPercent) }}</td>
              <td data-label="超支金额" class="num" :class="{ excess: overBudget(day, basis) }">
                {{ day[basis].remainingCny === null ? '—' : yuan(overBudget(day, basis) ?? '0') }}
              </td>
              <td data-label="状态">
                <span :class="{ excess: overBudget(day, basis), caution: day[basis].level && !overBudget(day, basis),
                  muted: day[basis].remainingCny === null }">{{ executionState(day, basis) }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="rows.length" class="muted field-hint">点击费用日期查看当日预算。导出文件只包含表中列出的日期。</p>
    </template>
  </Overlay>
</template>

<style scoped>
.filters { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)) auto; align-items: end; gap: .8rem; margin-bottom: 1.35rem; }
.filters button { min-height: 2.4rem; }
.coverage, .toggle { display: flex; align-items: center; flex-wrap: wrap; gap: .45rem; }
.coverage { justify-content: space-between; margin-bottom: .75rem; }
.coverage, dt, small, h2 span { color: var(--muted); font-size: .82rem; font-weight: 400; }
.coverage strong { color: var(--text); }
.totals { display: grid; gap: .8rem; grid-template-columns: repeat(3, minmax(0, 1fr)); }
dd { font-weight: 600; font-size: clamp(1.05rem, 2vw, 1.4rem); margin: .22rem 0; }
.details { margin: 1.4rem 0 .65rem; }
.toggle input { width: 1rem; height: 1rem; accent-color: var(--data); }
.excess { color: var(--danger); }
.caution { color: var(--warning); }
td small { display: block; font-size: .76rem; }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th:first-child { width: 7.4rem; }
  th:last-child { width: 6.5rem; }
  th:nth-child(4) { width: 6.3rem; }
}
@media (max-width: 640px) {
  .filters { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .filters input { padding-inline: .3rem; font-size: .82rem; }
  .totals { gap: .5rem; }
  dt, small { font-size: .76rem; }
  .segmented button { padding-inline: .6rem; }
}
</style>
