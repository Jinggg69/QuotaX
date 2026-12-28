<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiError, errorMessage } from './api'
import { yuan } from './analysis'
import { decimal } from './cost'
import { formatShanghaiTime } from './billing'
import { fetchAlertDetail, progressWidth, resolveAlert, type AlertDetail } from './costBudget'
import BudgetHistory from './BudgetHistory.vue'
import ModelName from './ModelName.vue'
import Overlay from './Overlay.vue'
import ProviderBillDetail from './ProviderBillDetail.vue'
import SubmitButton from './SubmitButton.vue'
import { useSuccessFeedback } from './useSuccessFeedback'

const props = defineProps<{ id: string }>()
const emit = defineEmits<{ close: []; changed: [] }>()
const detail = ref<AlertDetail>()
const alert = computed(() => detail.value?.alert)
const dimensions = computed(() => alert.value?.appId ? ['models'] as const : ['applications', 'models'] as const)
const loading = ref(false)
const saving = ref(false)
const note = ref('')
const error = ref('')
const conflict = ref(false)
const evidence = ref(false)
const historyOpen = ref(false)
const { succeeded, showSuccess } = useSuccessFeedback()
const request = new AbortController()

// 拉取预警及触发时的证据，阅读详情本身不修改团队共享状态。
async function load() {
  if (loading.value || saving.value) return
  loading.value = true
  error.value = ''
  try {
    detail.value = await fetchAlertDetail(props.id, request.signal)
    if (conflict.value) emit('changed')
    conflict.value = false
  } catch (failure) {
    if (!request.signal.aborted) error.value = errorMessage(failure)
  } finally { loading.value = false }
}

// 提交处置结果并刷新待办，发生竞争时保留草稿直至主动查看既有记录。
async function resolve() {
  if (!note.value.trim() || alert.value?.resolvedAt || saving.value || loading.value || conflict.value) return
  saving.value = true
  error.value = ''
  try {
    const result = await resolveAlert(props.id, note.value)
    showSuccess(() => {
      detail.value = result
      emit('changed')
    })
  } catch (failure) {
    error.value = errorMessage(failure)
    conflict.value = failure instanceof ApiError && failure.status === 409
  } finally { saving.value = false }
}

// 打开时读取当前处置状态。
onMounted(load)
// 关闭抽屉后中止未完成的只读请求。
onBeforeUnmount(() => request.abort())
</script>

<template>
  <Overlay v-slot="{ dismiss }" kind="wide" title="预警核查" :locked="saving || succeeded" @close="emit('close')">
    <p v-if="loading && !detail" role="status" class="muted">正在加载触发依据…</p>
    <p v-else-if="!detail && error" role="alert" class="error">{{ error }} <button class="quiet" @click="load">重试</button></p>
    <template v-if="detail && alert">
      <div class="panel-heading">
        <h2>{{ alert.date }}　{{ alert.basis === 'ESTIMATED' ? '本地估算' : '供应商确认' }}</h2>
        <span v-if="alert.level === 'LIMIT'" class="badge badge-danger">预算已用尽</span>
        <span v-else class="badge badge-warning">达到 {{ alert.thresholdPercent }}%</span>
      </div>
      <p class="muted meta">{{ formatShanghaiTime(alert.triggeredAt) }} 触发　
        {{ alert.appName || alert.appId || '共享预算' }}　
        <button class="link-button" @click="historyOpen = true">预算版本 V{{ alert.budgetVersion }}</button>
      </p>
      <dl class="metric-strip">
        <div><dt>触发金额</dt><dd>{{ yuan(alert.amountCny) }}</dd></div>
        <div v-if="alert.level === 'LIMIT'"><dt>超出预算</dt><dd>{{ yuan(detail.overBudgetCny) }}</dd></div>
        <div v-else><dt>触发线（{{ alert.thresholdPercent }}%）</dt><dd>{{ yuan(detail.thresholdCny) }}</dd></div>
        <div><dt>日预算</dt><dd>{{ yuan(alert.dailyCny) }}</dd></div>
      </dl>

      <section class="evidence" aria-label="费用来源">
        <div class="panel-heading">
          <h2>触发时的费用来源</h2>
          <button v-if="alert.billVersion" class="link-button" @click="evidence = true">查看原账单 V{{ alert.billVersion }}</button>
          <RouterLink v-else class="quota-link" target="_blank" rel="noopener"
            :to="{ path: '/cost-analysis', query: { startDate: alert.date, endDate: alert.date, appId: alert.appId || undefined } }">查看当日最新分析</RouterLink>
        </div>
        <p v-if="!detail.models.length && !detail.applications.length" class="muted">该预警未保存来源明细。当日最新统计可能与触发时不同。</p>
        <p v-else-if="alert.billVersion" class="muted">确认费用取自账单 V{{ alert.billVersion }}，仅按模型展示。</p>
        <p v-else-if="alert.appId" class="muted">按该应用触发时的估算费用计算占比。点击模型名可在新标签页查看该应用当日的最新明细。</p>
        <p v-else class="muted">占比按触发总额计算，应用展示前 10 名。点击应用或模型名可在新标签页查看当日最新明细。</p>
        <template v-for="dimension in dimensions" :key="dimension">
          <table v-if="detail[dimension].length" :aria-label="dimension === 'applications' ? '应用成本排行' : '模型费用构成'">
            <thead><tr>
              <th>{{ dimension === 'applications' ? '应用' : '模型' }}</th>
              <th v-if="!alert.billVersion" class="num calls">笔数</th>
              <th class="num">费用（元）</th><th class="num share">占比</th>
            </tr></thead>
            <tbody>
              <tr v-for="source in detail[dimension]" :key="source.key ?? 'unknown'">
                <td>
                  <RouterLink v-if="!alert.billVersion && source.key" class="quota-link" target="_blank" rel="noopener"
                    :to="{ path: '/model-costs', query: { date: alert.date, appId: dimension === 'applications' ? source.key : alert.appId || undefined,
                      modelName: dimension === 'models' ? source.key : undefined } }">
                    <ModelName v-if="dimension === 'models'" :name="source.displayName || source.key" />
                    <template v-else>{{ source.displayName || source.key }}</template>
                  </RouterLink>
                  <ModelName v-else :name="source.displayName || '未知模型'" />
                  <small v-if="dimension === 'applications' && source.displayName" class="muted">{{ source.key }}</small>
                </td>
                <td v-if="!alert.billVersion" class="num">{{ source.calls }}</td>
                <td class="num">{{ decimal(source.amountCny) }}</td>
                <td class="num">{{ source.sharePercent }}%<div class="meter" aria-hidden="true"><i :style="{ width: progressWidth(source.sharePercent) }"></i></div></td>
              </tr>
            </tbody>
          </table>
        </template>
      </section>

      <section class="resolution">
        <div class="panel-heading">
          <h2>{{ alert.resolvedAt ? '处置记录' : '处理预警' }}</h2>
          <span class="muted meta">{{ alert.acknowledgedAt ? alert.acknowledgedBy + ' 于 ' + formatShanghaiTime(alert.acknowledgedAt) + ' 已读' : '未读' }}</span>
        </div>
        <div v-if="alert.resolvedAt" class="resolved" role="status">
          <p>{{ detail.resolutionNote }}</p>
          <p class="field-hint muted">{{ alert.resolvedBy }} 于 {{ formatShanghaiTime(alert.resolvedAt) }} 处理完成</p>
        </div>
        <form v-else @submit.prevent="resolve">
          <label>处置说明
            <textarea v-model="note" rows="3" maxlength="500" required :disabled="saving || succeeded || loading"
              placeholder="说明费用变化原因和处理措施，请勿填写密钥或请求正文。"></textarea>
          </label>
          <p class="field-hint muted">提交后标记为已读和已处理，说明不可覆盖。不会修改预算或账单。</p>
          <p v-if="error" role="alert" class="error">{{ error }}</p>
          <footer class="ledger-actions">
            <button type="button" class="secondary" :disabled="saving || succeeded" @click="dismiss">取消</button>
            <button v-if="conflict" type="button" :disabled="loading" @click="load">查看已提交的记录</button>
            <SubmitButton v-else :pending="saving" :success="succeeded" :disabled="!note.trim() || loading"
              pending-label="提交中…" success-label="已处理">完成处理</SubmitButton>
          </footer>
        </form>
      </section>
      <BudgetHistory v-if="historyOpen" :app-id="alert.appId" :app-name="alert.appName || alert.appId || ''"
        :through-version="alert.budgetVersion" @close="historyOpen = false" />
      <ProviderBillDetail v-if="evidence && alert.billVersion" :date="alert.date" :evidence-version="alert.billVersion" @close="evidence = false" />
    </template>
  </Overlay>
</template>

<style scoped>
.panel-heading { margin-bottom: .4rem; }
.meta, .evidence > p, dt { font-size: .82rem; }
.metric-strip { margin-block: 1.1rem 1.4rem; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 1rem; }
dt { color: var(--muted); }
dd { font-size: 1.25rem; font-weight: 600; margin-top: .25rem; overflow-wrap: anywhere; }
table { margin-top: .85rem; table-layout: fixed; }
th { position: static; }
th:first-child { width: 38%; }
.calls { width: 13%; }
.share { width: 18%; }
td .quota-link { display: inline; font-size: inherit; }
small { display: block; line-height: 1.4; font-family: var(--mono); }
.meter { background: var(--selected); height: 4px; margin-top: .3rem; }
.meter i { display: block; height: 100%; background: var(--data); }
.resolution { margin-top: 1.55rem; }
.resolved { border-left: 3px solid var(--success); padding-left: .9rem; white-space: pre-wrap; }
footer { margin-top: 1rem; justify-content: flex-end; }
@media (max-width: 550px) {
  .metric-strip { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  dd { font-size: 1.05rem; }
  th, td { padding: .45rem .2rem; font-size: .78rem; }
  th:first-child { width: 32%; }
  .share { width: 20%; }
}
</style>
