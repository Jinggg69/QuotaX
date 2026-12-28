<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { yuan } from './analysis'
import { ApiError, errorMessage } from './api'
import { formatShanghaiTime } from './billing'
import { decimal } from './cost'
import { downloadCsv } from './csv'
import { billDetailCsv } from './providerBillReports'
import { differences, fetchBill, recheckBill, reviewBill, type BillLine, type ProviderBill } from './providerBills'
import { formatPoints } from './quota'
import Icon from './Icon.vue'
import ModelName from './ModelName.vue'
import Overlay from './Overlay.vue'
import ProviderBillImport from './ProviderBillImport.vue'
import SubmitButton from './SubmitButton.vue'
import { useSuccessFeedback } from './useSuccessFeedback'

const props = defineProps<{ date: string; initial?: ProviderBill; evidenceVersion?: number; changedVersion?: number }>()
const emit = defineEmits<{ close: []; changed: [] }>()
const bill = ref(props.initial)
const latest = ref(props.initial?.version ?? 0)
const historical = computed(() => props.evidenceVersion !== undefined || bill.value?.version !== latest.value)
const checked = ref(false)
const needsRecheck = computed(() => !checked.value && !historical.value
  && props.changedVersion !== undefined && props.changedVersion === bill.value?.version)
const operations = { IMPORT: '导入', CORRECT: '更正', RECHECK: '重新核对' }
const loading = ref(false)
const error = ref('')
const message = ref(props.initial ? '已载入账单核对结果。' : '')
const editing = ref(false)
const reviewing = ref<BillLine>()
const reason = ref('')
const reviewError = ref('')
const stale = ref(false)
const saving = ref(false)
const { succeeded, showSuccess } = useSuccessFeedback()
const busy = computed(() => saving.value || succeeded.value)

// 预警引用始终读取触发版本，普通账单可切换历史版本。
async function load(version?: number) {
  if (loading.value || busy.value) return
  loading.value = true
  error.value = message.value = ''
  bill.value = undefined
  try {
    const result = await fetchBill(props.date, props.evidenceVersion ?? version)
    if (version === undefined) latest.value = result.version
    bill.value = result
  } catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}

// 直接导出正在查阅的账单，包含历史回看或预警关联的固定版本。
function exportDetail() {
  const current = bill.value
  if (!current || busy.value || loading.value) return
  downloadCsv(`provider-bill-${current.date}-v${current.version}.csv`, billDetailCsv(current))
}

// 选择当前版本时重新请求最新版本，兼容其他运营人员的并发更正。
function switchVersion(event: Event) {
  const version = Number((event.target as HTMLSelectElement).value)
  void load(version === latest.value ? undefined : version)
}

// 更正、复核及重新核对共用后端回执，同时刷新背景账单列表。
function update(result: ProviderBill, notice: string) {
  bill.value = result
  latest.value = result.version
  message.value = notice
  error.value = ''
  editing.value = false
  reviewing.value = undefined
  emit('changed')
}

// 重新读取本地证据并解除旧快照的复核限制，区分版本变化与数据恢复。
async function recheck() {
  if (!bill.value || busy.value || historical.value) return
  saving.value = true
  error.value = message.value = ''
  try {
    const result = await recheckBill(props.date)
    checked.value = true
    update(result, result.version === latest.value ? '核对完成，数据未变化。' : '核对结果已更新至 V' + result.version + '。')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}

// 复核前清除上一条差异的输入和错误。
function startReview(line: BillLine) {
  reason.value = reviewError.value = ''
  stale.value = false
  reviewing.value = line
}

// 仅提交当前版本的未处理差异，保留错误回执和输入内容供核查。
async function review() {
  const line = reviewing.value
  if (!bill.value || !line || !reason.value.trim() || busy.value || stale.value || historical.value) return
  saving.value = true
  reviewError.value = ''
  try {
    const result = await reviewBill(bill.value, line.modelName, reason.value.trim())
    showSuccess(() => update(result, '已记录 ' + line.modelName + ' 的复核结果。'))
  } catch (failure) {
    reviewError.value = errorMessage(failure)
    stale.value = failure instanceof ApiError && failure.status === 409
  } finally { saving.value = false }
}

// 将未知用量与实际零用量分开显示。
function tokens(value: string | null) {
  return value === null ? '—' : formatPoints(value)
}

// 导入后直接使用刚返回的结果，普通打开时读当前版本。
onMounted(() => { if (!props.initial) void load() })
</script>

<template>
  <Overlay kind="wide" :title="date + ' 账单核对'" :locked="busy" @close="emit('close')">
    <p v-if="loading" role="status" class="muted">正在加载账单明细…</p>
    <p v-if="error" role="alert" class="error">{{ error }} <button class="quiet" @click="load()">{{ evidenceVersion ? '重试' : '加载当前版本' }}</button></p>
    <template v-if="bill">
      <p v-if="needsRecheck" role="status" class="warning">
        账期检查发现本地用量已变化。下方是 V{{ bill.version }} 保存的记录，请先重新核对。
      </p>
      <div class="panel-heading">
        <div class="heading-inline">
          <strong v-if="evidenceVersion">预警关联账单 V{{ evidenceVersion }}</strong>
          <select v-else :value="bill.version" aria-label="账单版本" :disabled="busy" @change="switchVersion">
            <option v-for="n in latest" :key="n" :value="latest - n + 1">V{{ latest - n + 1 }}{{ n === 1 ? '（当前）' : '' }}</option>
          </select>
          <span class="muted">{{ bill.operatorName }} 于 {{ formatShanghaiTime(bill.createdAt) }} {{ operations[bill.operation] }}</span>
        </div>
        <div v-if="!historical" class="ledger-actions">
          <button class="secondary" :disabled="busy" @click="editing = true">更正账单</button>
          <button :disabled="busy" @click="recheck"><Icon name="refresh" :size="16" />{{ saving && !reviewing ? '核对中…' : '重新核对' }}</button>
        </div>
        <button v-else-if="!evidenceVersion" class="secondary" @click="load()">返回当前版本</button>
      </div>
      <p v-if="historical" class="warning">{{ evidenceVersion ? '正在查看预警触发时的账单，仅供查阅。' : '正在查看历史版本，仅供查阅。' }}</p>
      <p v-if="message" class="receipt" role="status"><Icon name="check" :size="16" />{{ message }}</p>
      <dl class="totals metric-strip">
        <div><dt>供应商费用</dt><dd>{{ yuan(bill.billedCny) }}</dd></div>
        <div><dt>整日确认费用</dt><dd>{{ yuan(bill.confirmedCny) }}</dd></div>
        <div><dt>待复核项</dt><dd :class="{ attention: bill.openCount }">{{ bill.openCount }}</dd></div>
      </dl>
      <div class="panel-heading detail-export">
        <span class="muted">V{{ bill.version }} · {{ bill.lines.length }} 个模型{{ bill.lines.some(line => line.reviewedBy) ? ' · 含复核人和依据' : '' }}</span>
        <button class="link-button" :disabled="busy" @click="exportDetail">导出明细 CSV</button>
      </div>
      <p v-if="!bill.lines.length" class="empty">当天供应商与本地均无明细。</p>
      <article v-for="line in bill.lines" :key="line.modelName">
        <header class="panel-heading">
          <div class="heading-inline">
            <h3><ModelName :name="line.modelName" provider="deepseek" /></h3>
            <span v-if="line.status === 'OPEN'" class="badge badge-danger">待复核</span>
            <span v-else class="badge badge-success">{{ line.status === 'MATCHED' ? '自动匹配' : '已复核' }}</span>
          </div>
          <div class="ledger-actions">
            <RouterLink class="quota-link" :to="{ path: '/model-costs', query: { date, modelName: line.modelName } }">查看本地调用</RouterLink>
            <button v-if="!historical && line.status === 'OPEN' && !line.pending" class="quiet"
              :disabled="busy || needsRecheck" @click="startReview(line)">复核差异</button>
          </div>
        </header>
        <p v-if="line.differences.length" class="difference" :class="{ attention: line.status === 'OPEN' }">
          {{ line.differences.map(key => differences[key]).join('、') }}
        </p>
        <table :aria-label="line.modelName + ' 费用与用量对比'">
          <thead><tr><th>来源</th><th>费用（元）</th><th>输入 Token</th><th>输出 Token</th></tr></thead>
          <tbody>
            <tr><th scope="row">供应商</th><td>{{ decimal(line.billedCny) }}</td><td>{{ tokens(line.billedInput) }}</td><td>{{ tokens(line.billedOutput) }}</td></tr>
            <tr><th scope="row">本地估算</th><td>{{ decimal(line.estimatedCny) }}</td><td>{{ tokens(line.localInput) }}</td><td>{{ tokens(line.localOutput) }}</td></tr>
          </tbody>
        </table>
        <div class="result">
          <span>差额（供应商 − 本地） <strong :class="{ attention: line.deltaCny && line.deltaCny !== '0' }">{{ yuan(line.deltaCny) }}</strong></span>
          <span>确认费用 <strong>{{ yuan(line.confirmedCny) }}</strong></span>
        </div>
        <p class="muted field-hint">已结算 {{ line.settled }} 笔　依据不足 {{ line.incomplete }} 笔　未结束 {{ line.pending }} 笔</p>
        <p v-if="line.pending && !historical" class="warning">请先处理未结束的调用，再重新核对账单。</p>
        <div v-if="line.reviewedAt" class="review-note">
          <p>{{ line.reason }}</p>
          <p class="muted field-hint">{{ line.reviewedBy }} 于 {{ formatShanghaiTime(line.reviewedAt) }} 复核</p>
        </div>
      </article>
      <ProviderBillImport v-if="editing" :current="bill" @close="editing = false"
        @saved="update($event, $event.version === latest ? '账单内容未变化。' : '已保存更正并重新核对。')"
        @existing="editing = false; load()" />
      <Overlay v-if="reviewing" v-slot="{ dismiss }" title="复核差异" kind="confirm" :locked="busy" @close="reviewing = undefined">
        <form class="review-form" @submit.prevent="review">
          <p>{{ date }}　V{{ bill.version }}<br><ModelName :name="reviewing.modelName" provider="deepseek" /></p>
          <p>{{ reviewing.differences.map(key => differences[key]).join('、') }}</p>
          <p class="form-surface">{{ reviewing.billedCny === null ? '仅记录复核结果，确认费用仍为空。' : '复核后将按供应商金额 ' + yuan(reviewing.billedCny) + ' 确认费用。' }}内部点数不变。</p>
          <label>复核依据<textarea v-model="reason" rows="4" maxlength="500" required :disabled="busy"
            placeholder="说明差异原因和核实结果，请勿填写密钥或请求正文。"></textarea></label>
          <p v-if="reviewError" role="alert" class="error">{{ reviewError }}</p>
          <div class="ledger-actions">
            <button type="button" class="secondary" :disabled="busy" @click="dismiss">取消</button>
            <button v-if="stale" type="button" @click="reviewing = undefined; load()">加载当前版本</button>
            <SubmitButton v-else :pending="saving" :success="succeeded" :disabled="!reason.trim()"
              pending-label="提交中…" success-label="已复核">确认复核</SubmitButton>
          </div>
        </form>
      </Overlay>
    </template>
  </Overlay>
</template>

<style scoped>
select { width: auto; }
.panel-heading { font-size: .82rem; }
.heading-inline { min-width: 0; }
.receipt { display: flex; gap: .4rem; align-items: center; color: var(--success); margin-bottom: .85rem; }
.totals { display: grid; grid-template-columns: 1fr 1fr .55fr; gap: 1rem; }
dt, .result { color: var(--muted); font-size: .82rem; }
dd { font-size: 1.35rem; font-weight: 600; }
.attention, strong.attention { color: var(--danger); }
article { padding-block: 1.35rem; border-bottom: 1px solid var(--line-strong); }
.detail-export { font-size: .82rem; margin: .8rem 0 0; }
article .panel-heading { margin-bottom: .7rem; }
.difference { margin: .4rem 0 .75rem; }
table { table-layout: fixed; }
th, td { text-align: right; position: static; }
th:first-child { text-align: left; width: 20%; }
tbody th { font-size: .84rem; color: var(--text); }
thead th, .result { background: var(--surface); }
.result { display: flex; justify-content: space-between; gap: .5rem; flex-wrap: wrap; padding: .7rem .75rem; }
strong { color: var(--text); }
.review-note { border-left: 3px solid var(--data); padding-left: .8rem; margin-top: .85rem; }
.review-form { display: grid; gap: 1rem; }
.review-form .ledger-actions { justify-content: flex-end; }
@media (max-width: 550px) {
  .totals { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  dd { font-size: 1.1rem; }
  th, td { padding: .5rem .2rem; font-size: .78rem; }
  th:first-child { width: 19%; }
  th:nth-child(2) { width: 29%; }
}
</style>
