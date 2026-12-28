<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { yuan } from './analysis'
import { api, errorMessage } from './api'
import { formatShanghaiTime, shanghaiToday } from './billing'
import { fetchBudget, progressWidth, warningAmount, type BudgetReport } from './costBudget'
import BudgetAlerts from './BudgetAlerts.vue'
import BudgetExecution from './BudgetExecution.vue'
import BudgetHistory from './BudgetHistory.vue'
import BudgetSettings from './BudgetSettings.vue'
import Icon from './Icon.vue'
import ModelName from './ModelName.vue'

const date = ref(shanghaiToday())
const today = ref(date.value)
const route = useRoute()
const router = useRouter()
const appId = computed(() => String(route.query.appId || ''))
const apps = ref<{ id: string; name: string }[]>([])
const appName = computed(() => apps.value.find(app => app.id === appId.value)?.name || appId.value)
const appsError = ref('')
const options = new AbortController()
const report = ref<BudgetReport>()
const policy = computed(() => report.value?.budget)
const editing = ref(false)
const historyOpen = ref(false)
const executionOpen = ref(false)
const loading = ref(false)
const checking = ref(false)
const error = ref('')
const notice = ref('')
const refresh = ref(0)
const header = ref<HTMLElement>()
const sources = computed(() => appId.value ? ['estimated'] as const : ['estimated', 'confirmed'] as const)
let request: AbortController | undefined
let timer: number

// 加载应用选项失败时仍保留共享预算和当前应用的访问入口。
async function loadApps() {
  appsError.value = ''
  try {
    apps.value = await api('/apps', { signal: options.signal })
  } catch (failure) {
    if (!options.signal.aborted) appsError.value = errorMessage(failure)
  }
}

// 切换日期或应用时清空旧报表，避免把其他范围的金额或版本带入设置。
async function load(day: string, check = false, background = false) {
  if (!day || checking.value) return
  request?.abort()
  request = new AbortController()
  const { signal } = request
  date.value = day
  loading.value = true
  checking.value = check
  if (!background) notice.value = ''
  error.value = ''
  if (report.value?.date !== day || (report.value.appId ?? '') !== appId.value) report.value = undefined
  try {
    const result = await fetchBudget(day, check, signal, appId.value)
    if (signal.aborted) return
    if ((result.appId ?? '') !== appId.value) throw new Error('预算范围不一致，请刷新页面后重试。')
    report.value = result
    if (check) {
      notice.value = result.monitoringEnabled ? '费用已重新检查，预警记录已刷新。' : '当前预警已暂停，仅刷新费用。'
      refresh.value++
    }
  } catch (failure) {
    if (!signal.aborted) error.value = errorMessage(failure)
  } finally {
    if (!signal.aborted) loading.value = checking.value = false
  }
}

// 将范围保留在地址栏，返回成本明细后仍能定位同一应用。
function changeApp(id: string) {
  void router.replace({ path: '/cost-budget', query: { appId: id || undefined } })
}

// 从预警直接定位对应预算和日期。
function showDay(day: string, id: string | null = appId.value) {
  if (checking.value) return
  if ((id ?? '') === appId.value) void load(day)
  else {
    date.value = day
    changeApp(id ?? '')
  }
  header.value?.focus({ preventScroll: true })
  header.value?.scrollIntoView({ block: 'start' })
}

// 预算设置只生效于今天及以后，保存后直接展示后端已检查的报告。
function saved(result: BudgetReport) {
  editing.value = false
  report.value = result
  today.value = date.value = result.date
  error.value = ''
  notice.value = result.budget?.enabled ? '日预算已保存，已检查今天的费用。' : '预警已暂停，已有记录仍可查看。'
  refresh.value++
}

// 可见页面按分钟更新，跨上海午夜自动切换今天，历史回看不跳转。
function poll() {
  if (document.hidden || editing.value || loading.value) return
  const follow = date.value === today.value
  today.value = shanghaiToday()
  void load(follow ? today.value : date.value, false, true)
  refresh.value++
}

// 切换应用时关闭旧范围的设置、执行报表和历史，放弃未完成的查询。
watch(appId, () => {
  editing.value = historyOpen.value = executionOpen.value = false
  checking.value = false
  void load(date.value)
})

// 初次读取应用选项与今天的预算，并注册可见性刷新。
onMounted(() => {
  void loadApps()
  void load(date.value)
  timer = window.setInterval(poll, 60000)
  document.addEventListener('visibilitychange', poll)
})
// 退出页面后停止轮询，丢弃尚未完成的查询。
onBeforeUnmount(() => {
  window.clearInterval(timer)
  document.removeEventListener('visibilitychange', poll)
  request?.abort()
  options.abort()
})
</script>

<template>
  <header ref="header" tabindex="-1" class="page-title panel-heading">
    <div>
      <h1>成本预算</h1>
      <p class="muted field-hint"><ModelName name="DeepSeek" provider="deepseek" />　{{ appId ? appName + ' · 应用日预算' : '全部应用共享日预算' }}</p>
    </div>
    <div class="ledger-actions">
      <button class="secondary" :disabled="checking || !report" @click="executionOpen = true">执行报表</button>
      <button v-if="policy?.enabled && report?.monitoringEnabled" class="secondary" :disabled="loading" @click="load(date, true)">
        <Icon name="refresh" :size="16" />{{ checking ? '检查中…' : '立即检查' }}
      </button>
      <button v-if="date === today" :disabled="loading || !report" @click="editing = true">设置日预算</button>
      <button v-else :disabled="checking" @click="showDay(today)">返回今天</button>
    </div>
  </header>

  <section class="panel" aria-label="预算使用情况">
    <div class="panel-heading toolbar">
      <div class="ledger-actions filters">
        <label>预算范围
          <select :value="appId" :disabled="checking" @change="changeApp(($event.target as HTMLSelectElement).value)">
            <option value="">共享预算</option>
            <option v-if="appId && !apps.some(app => app.id === appId)" :value="appId">{{ appId }}</option>
            <optgroup v-if="apps.length" label="应用预算">
              <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }} · {{ app.id.slice(0, 8) }}</option>
            </optgroup>
          </select>
        </label>
        <label>费用日期（上海）<input type="date" :value="date" min="1970-01-01" :max="today" :disabled="checking"
          @change="load(($event.target as HTMLInputElement).value || today)"></label>
      </div>
      <div v-if="policy" class="ledger-actions">
        <span>V{{ policy.version }}　{{ policy.operatorName }} 于 {{ formatShanghaiTime(policy.updatedAt) }} 设置</span>
        <button class="link-button" @click="historyOpen = true">设置记录</button>
      </div>
    </div>
    <p v-if="appsError" class="error" role="alert">应用列表加载失败。{{ appsError }} <button class="quiet" @click="loadApps">重试</button></p>
    <p v-if="error" class="error" role="alert">{{ error }} <button class="quiet" @click="load(date)">重试</button></p>
    <p v-if="!report && loading" class="muted" role="status">正在加载预算…</p>
    <template v-if="report">
      <p v-if="notice" role="status" class="receipt"><Icon name="check" :size="16" />{{ notice }}</p>
      <div v-if="!policy" class="form-surface intro">
        <h2>{{ date === today ? '尚未设置日预算' : '该日期没有生效的预算' }}</h2>
        <p class="muted">设置预算后，费用达到提醒比例和预算上限时会产生站内预警。预警不会阻断调用。</p>
      </div>
      <div v-else class="metric-strip summary">
        <div><span>日预算</span><strong>{{ yuan(policy.dailyCny) }}</strong></div>
        <div><span>提前提醒 · {{ policy.warningPercent }}%</span><strong>{{ yuan(warningAmount(policy.dailyCny, policy.warningPercent)) }}</strong></div>
        <div>
          <span>{{ date === today ? '预警状态' : '当日预警状态' }}</span>
          <p :class="policy.enabled ? 'enabled' : 'muted'">{{ policy.enabled ? '已启用' : '已暂停' }}</p>
        </div>
      </div>
      <p v-if="date !== today && policy?.enabled && !report.monitoringEnabled" class="warning">
        当前预警已暂停。历史费用仍按当天的预算展示，暂停期间不产生新预警。
      </p>
      <p v-else-if="policy?.enabled && !report.autoScanEnabled" class="warning">
        后台自动检查已关闭。保存预算时会检查今天的费用，也可点击「立即检查」核查所选日期。
      </p>

      <div class="comparison" :class="{ scoped: appId }">
        <article v-for="source in sources" :key="source">
          <div class="panel-heading">
            <h2>{{ source === 'estimated' ? '本地估算费用' : '供应商确认费用' }}</h2>
            <RouterLink v-if="source === 'estimated'" class="quota-link"
              :to="{ path: '/model-costs', query: { date, appId: appId || undefined } }">查看模型成本</RouterLink>
            <RouterLink v-else-if="date !== today" class="quota-link" :to="{ path: '/provider-bills', query: { date } }">查看供应商账单</RouterLink>
          </div>
          <div class="amount" :class="report[source].level">
            <strong>{{ yuan(report[source].amountCny) }}</strong>
            <span v-if="report[source].usedPercent !== null">
              已使用 {{ report[source].usedPercent }}%{{ report[source].level === 'LIMIT' ? ' · 预算已用尽'
                : report[source].level === 'WARNING' ? ' · 达到提醒线' : '' }}
            </span>
          </div>
          <div v-if="policy?.enabled" class="track" :class="[report[source].level, { unknown: report[source].amountCny === null }]" aria-hidden="true">
            <div :style="{ width: progressWidth(report[source].usedPercent) }"></div>
            <i :style="{ left: policy.warningPercent + '%' }"></i>
          </div>
          <p v-if="report[source].remainingCny !== null">
            {{ report[source].remainingCny?.startsWith('-') ? '超出预算' : '剩余预算' }}
            {{ yuan(report[source].remainingCny?.replace(/^-/, '') ?? null) }}
          </p>
          <p v-if="source === 'estimated'" class="field-hint muted">
            已估算 {{ report.estimatedCount }} 笔　
            <span :class="{ caution: report.missingCount }">依据不足 {{ report.missingCount }} 笔</span>　
            待核验 {{ report.pendingCount }} 笔
          </p>
          <p v-else class="field-hint muted">
            {{ report.billVersion === null ? (date === today ? '当天结束后可导入供应商账单。' : '当天尚未导入供应商账单。')
              : '账单 V' + report.billVersion + (report.confirmed.amountCny === null ? ' 暂无整日确认金额。' : ' 已完成整日核对。') }}
          </p>
        </article>
      </div>
      <p v-if="appId" class="muted field-hint">该应用的估算费用也计入共享预算。两份预算独立预警，供应商确认费用仅用于共享预算。</p>
      <p v-else class="muted field-hint">两种费用分别与日预算比较，不相加。缺少依据的调用未计入估算，破折号表示暂无金额。</p>
    </template>
  </section>

  <BudgetAlerts :key="appId" :app-id="appId" :refresh="refresh" @day="showDay" />
  <BudgetExecution v-if="executionOpen" :app-id="appId" :app-name="appName" :date="date" :today="today"
    @day="executionOpen = false; showDay($event)" @close="executionOpen = false" />
  <BudgetHistory v-if="historyOpen && report" :app-id="report.appId" :app-name="appName" @close="historyOpen = false" />
  <BudgetSettings v-if="editing && report" :current="report.budget" :app-id="report.appId" :app-name="appName" @close="editing = false"
    @saved="saved" @reload="editing = false; load(today)" />
</template>

<style scoped>
.page-title { scroll-margin-top: 4rem; }
.page-title:focus { outline: none; }
.page-title .field-hint { margin-top: .35rem; overflow-wrap: anywhere; }
.toolbar { color: var(--muted); font-size: .82rem; }
.toolbar label { display: flex; align-items: center; gap: .7rem; white-space: nowrap; }
.toolbar input { width: auto; }
.toolbar select { width: 13rem; text-overflow: ellipsis; }
.filters { column-gap: 1.2rem; }
.comparison.scoped { grid-template-columns: minmax(0, 1fr); }
.receipt { margin: .5rem 0 1rem; color: var(--success); }
.intro h2 { margin-bottom: .4rem; }
.summary { display: grid; grid-template-columns: 1fr 1fr .7fr; }
.summary > div + div, article + article { border-left: 1px solid var(--line); padding-left: var(--pad); }
.summary > div, article { min-width: 0; padding-right: 1rem; overflow-wrap: anywhere; }
.summary span { color: var(--muted); font-size: .83rem; }
.summary strong, .amount strong { display: block; margin-top: .28rem; line-height: 1.3; font-weight: 600; font-size: clamp(1.25rem, 2.1vw, 1.75rem); }
.summary p { margin-top: .45rem; font-weight: 600; }
.enabled, .receipt { display: flex; align-items: center; gap: .45rem; color: var(--success); }
.enabled::before { content: ''; width: 7px; height: 7px; border-radius: 50%; background: currentColor; }
.comparison { display: grid; grid-template-columns: 1fr 1fr; padding-block: 1.45rem; border-bottom: 1px solid var(--line-strong); }
article:last-child { padding-right: 0; }
article .panel-heading { margin-bottom: .55rem; }
.amount { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: baseline; gap: .4rem; color: var(--selection-text); }
.amount strong { font-size: 1.4rem; color: var(--text); }
.track { position: relative; background: var(--selected); color: var(--data); height: .55rem; margin: 1rem 0; }
.track > div { height: 100%; background: currentColor; }
.track i { position: absolute; top: -5px; bottom: -5px; border-left: 1px dashed var(--text); }
.track.unknown { background: transparent; border-block: 1px dashed var(--line-strong); }
.unknown i { display: none; }
.WARNING, .caution { color: var(--warning); }
.LIMIT { color: var(--danger); }
@media (max-width: 740px) {
  .filters, .filters label { width: 100%; justify-content: space-between; }
  .filters select, .filters input { width: 55%; min-width: 0; }
  .summary { grid-template-columns: 1fr 1fr; row-gap: 1rem; }
  .summary > div:last-child { grid-column: 1 / -1; border: 0; padding: 0; display: flex; align-items: center; gap: .75rem; }
  .summary p { margin: 0; }
  .comparison { grid-template-columns: 1fr; padding-block: 1.2rem; }
  article { padding: 0; }
  article + article { padding: 1rem 0 0; margin-top: 1rem; border-left: none; border-top: 1px solid var(--line); }
}
</style>
