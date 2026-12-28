<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { yuan } from './analysis'
import { errorMessage } from './api'
import { shanghaiYesterday } from './billing'
import { downloadCsv } from './csv'
import { billSummaryCsv } from './providerBillReports'
import { auditBills, billedTotal, billRange, fetchBills, type BatchReceipt, type BillAudit, type BillIssue,
  type BillQuery, type BillSummary, type ProviderBill } from './providerBills'
import FilterBar from './FilterBar.vue'
import Icon from './Icon.vue'
import ModelName from './ModelName.vue'
import ProviderBillAudit from './ProviderBillAudit.vue'
import ProviderBillBatch from './ProviderBillBatch.vue'
import ProviderBillDetail from './ProviderBillDetail.vue'
import ProviderBillImport from './ProviderBillImport.vue'
import ProviderBillRecheck from './ProviderBillRecheck.vue'

const requested = useRoute().query.date
const filters = ref(typeof requested === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(requested)
  && Number.isFinite(Date.parse(requested)) && requested <= shanghaiYesterday()
  ? billRange(1, requested) : billRange(30))
const applied = ref({ ...filters.value })
const rows = ref<BillSummary[]>([])
const auditing = ref(false)
const audit = ref<BillAudit>()
const loading = ref(false)
const error = ref('')
const selected = ref('')
const imported = ref<ProviderBill>()
const adding = ref(false)
const requestedDate = ref<string>()
const changedVersion = ref<number>()
const rechecking = ref<BillIssue[]>([])
const batching = ref(false)
const pending = computed(() => rows.value.reduce((sum, row) => sum + row.openCount, 0))
const total = computed(() => billedTotal(rows.value))
const missing = computed(() => rows.value.filter(row => row.billedCny === null).length)
let request: AbortController | undefined

// 账单和账期检查共用日期范围与取消逻辑，检查时读取该时段全部状态。
async function load(query: BillQuery, check = false) {
  request?.abort()
  request = new AbortController()
  const { signal } = request
  auditing.value = check
  applied.value = { ...query, openOnly: !check && query.openOnly }
  if (check) filters.value = { ...applied.value }
  error.value = ''
  loading.value = true
  try {
    if (!query.startDate || !query.endDate || query.startDate > query.endDate
      || Date.parse(query.endDate) - Date.parse(query.startDate) >= 90 * 86400000) {
      throw new Error('请按先后顺序选择日期，查询范围最多 90 天。')
    }
    if (check) {
      const result = await auditBills(applied.value, signal)
      if (!signal.aborted) audit.value = result
    } else {
      const result = await fetchBills(applied.value, signal)
      if (!signal.aborted) rows.value = result
    }
  } catch (failure) {
    if (!signal.aborted) error.value = errorMessage(failure)
  } finally {
    if (!signal.aborted) loading.value = false
  }
}

// 仅导出表格当前显示的查询结果，文件名沿用已提交的日期与状态条件。
function exportSummary() {
  if (loading.value || error.value || auditing.value || !rows.value.length) return
  const { startDate, endDate, openOnly } = applied.value
  downloadCsv(`provider-bills-${startDate}-${endDate}${openOnly ? '-open' : ''}.csv`, billSummaryCsv(rows.value))
}

// 漏账补录固定目标日期，其他问题打开当前版本，数据变化时提醒先重核。
function handleIssue(row: BillIssue) {
  if (row.issue === 'MISSING') {
    requestedDate.value = row.date
    adding.value = true
  } else {
    if (row.issue === 'CHANGED') changedVersion.value = row.version ?? undefined
    selected.value = row.date
  }
}

// 离开补录后恢复普通导入的可选日期。
function closeImport() {
  adding.value = false
  requestedDate.value = undefined
}

// 补录后刷新原账期检查，普通导入按账单日期刷新列表，并直接显示核对回执。
function showImport(bill: ProviderBill) {
  const fromAudit = !!requestedDate.value
  closeImport()
  imported.value = bill
  selected.value = bill.date
  const { startDate, endDate } = applied.value
  filters.value = bill.date < startDate || bill.date > endDate || error.value
    ? billRange(1, bill.date) : { ...applied.value, openOnly: false }
  void load(filters.value, fromAudit)
}

// 批量导入成功后按回执中的首尾日期展示所有相关账单。
function showBatch({ bills }: BatchReceipt) {
  filters.value = { startDate: bills[0].date, endDate: bills[bills.length - 1].date, openOnly: false }
  void load(filters.value)
}

// 清除导入回执，重新打开日期时始终获取最新版本。
function closeDetail() {
  selected.value = ''
  changedVersion.value = undefined
  imported.value = undefined
}

// 首次进入加载最近 30 个完整上海自然日。
onMounted(() => load(filters.value))
// 离开账单页后取消列表请求。
onBeforeUnmount(() => request?.abort())
</script>

<template>
  <header class="page-title panel-heading">
    <div>
      <h1>供应商账单</h1>
      <p class="muted field-hint"><ModelName name="DeepSeek" provider="deepseek" />　人民币结算 · 上海时间</p>
    </div>
    <div class="heading-inline">
      <button class="secondary" @click="batching = true">批量导入</button>
      <button @click="adding = true"><Icon name="upload" :size="17" />导入账单</button>
    </div>
  </header>
  <section class="panel" aria-label="按日核对">
    <FilterBar :summary="applied.startDate + ' 至 ' + applied.endDate + (auditing ? ' · 账期检查' : applied.openOnly ? ' · 待复核' : '')">
      <form class="usage-filters" @submit.prevent="load(filters)">
        <label>开始日期<input v-model="filters.startDate" type="date" min="1970-01-01" :max="shanghaiYesterday()" required></label>
        <label>结束日期<input v-model="filters.endDate" type="date" :min="filters.startDate" :max="shanghaiYesterday()" required></label>
        <label>核对状态
          <select v-model="filters.openOnly"><option :value="false">全部账单</option><option :value="true">仅待复核</option></select>
        </label>
        <div class="ledger-actions">
          <button><Icon name="search" :size="16" />查询账单</button>
          <button type="button" class="secondary" @click="load(filters, true)">检查账期</button>
        </div>
      </form>
    </FilterBar>

    <p v-if="loading" role="status" class="muted">{{ auditing ? '正在检查账期…' : '正在加载账单…' }}</p>
    <p v-else-if="error" role="alert" class="error">{{ error }} <button class="quiet" @click="load(applied, auditing)">重试</button></p>
    <ProviderBillAudit v-else-if="auditing && audit" :report="audit" @list="filters = { ...applied }; load(applied)"
      @handle="handleIssue" @batch="rechecking = $event" />
    <div v-else-if="!rows.length" class="empty">
      <Icon :name="applied.openOnly ? 'check' : 'compare'" :size="32" />
      <h2>{{ applied.openOnly ? '这段时间没有待复核的账单' : '这段时间还没有导入账单' }}</h2>
      <p v-if="!applied.openOnly">可手填或导入单日 JSON 账单，也可以用 CSV 批量导入多日账单。</p>
      <button v-if="applied.openOnly" class="secondary" @click="filters = { ...applied, openOnly: false }; load(filters)">查看全部账单</button>
      <button v-else class="secondary" @click="adding = true">导入首份账单</button>
    </div>
    <template v-else>
      <dl class="metric-strip balance-summary" aria-label="当前查询汇总">
        <div class="balance-available">
          <dt>供应商费用合计<span v-if="missing">（{{ missing }} 天无金额）</span></dt>
          <dd>{{ yuan(total) }}</dd>
        </div>
        <div><dt>账单天数</dt><dd>{{ rows.length }}</dd></div>
        <div><dt>待复核项</dt><dd :class="{ attention: pending }">{{ pending }}</dd></div>
      </dl>
      <div class="panel-heading summary-export">
        <span class="muted">{{ applied.startDate }} 至 {{ applied.endDate }} · {{ applied.openOnly ? '仅待复核' : '全部账单' }}</span>
        <button class="link-button" @click="exportSummary">导出汇总 CSV</button>
      </div>
      <div class="table-wrap" role="region" aria-label="每日供应商账单" tabindex="0">
        <table class="records">
          <thead><tr>
            <th>账单日期</th><th>版本</th><th class="num">供应商费用（元）</th><th class="num">确认费用（元）</th>
            <th>核对状态</th><th class="num">操作</th>
          </tr></thead>
          <tbody>
            <tr v-for="row in rows" :key="row.date" :class="{ 'row-selected': selected === row.date }">
              <td data-label="账单日期">{{ row.date }}</td>
              <td data-label="版本" class="muted">V{{ row.version }}</td>
              <td data-label="供应商费用（元）" class="num">{{ yuan(row.billedCny) }}</td>
              <td data-label="确认费用（元）" class="num">{{ yuan(row.confirmedCny) }}</td>
              <td data-label="核对状态">
                <span v-if="row.openCount" class="badge badge-danger">{{ row.openCount }} 项待复核</span>
                <span v-else-if="row.confirmedCny !== null" class="badge badge-success">已确认</span>
                <span v-else class="badge badge-neutral">无确认金额</span>
              </td>
              <td data-label="操作" class="num">
                <button class="link-button" :aria-label="'查看 ' + row.date + ' 账单'" @click="selected = row.date">
                  查看明细<Icon name="right" :size="14" />
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="muted field-hint">仅当所有模型均有供应商金额且核对完成，才显示整日确认费用。破折号表示暂无金额。</p>
    </template>
  </section>
  <ProviderBillImport v-if="adding" :requested-date="requestedDate" @close="closeImport" @saved="showImport" @existing="closeImport(); selected = $event" />
  <ProviderBillBatch v-if="batching" @close="batching = false" @saved="showBatch" @view="batching = false; selected = $event" />
  <ProviderBillRecheck v-if="rechecking.length" :days="rechecking" @close="rechecking = []"
    @refresh="load(applied, true)" @view="rechecking = []; selected = $event" />
  <ProviderBillDetail v-if="selected" :date="selected" :initial="imported" :changed-version="changedVersion"
    @close="closeDetail" @changed="load(applied, auditing)" />
</template>

<style scoped>
.page-title .field-hint { margin-top: .35rem; }
.metric-strip { margin-bottom: var(--gap); }
.summary-export { font-size: .82rem; margin-bottom: .65rem; }
.metric-strip dd { font-weight: 600; overflow-wrap: anywhere; }
.balance-available dd { color: var(--selection-text); }
.attention { color: var(--danger); }
.empty { border-block: 1px solid var(--line); padding-block: clamp(3rem, 10vh, 6rem); }
.empty h2 { color: var(--text); margin: .9rem 0 .3rem; }
.empty button { margin-top: 1.2rem; }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th:nth-child(2) { width: 10%; }
  th:nth-child(3), th:nth-child(4) { width: 22%; }
  th:nth-child(5) { padding-left: 2rem; width: 18%; }
  td:nth-child(5) { padding-left: 2rem; }
  th:last-child { width: 7rem; }
}
@media (max-width: 520px) {
  .usage-filters { grid-template-columns: minmax(0, 1fr); }
  .page-title { align-items: flex-start; }
}
</style>
