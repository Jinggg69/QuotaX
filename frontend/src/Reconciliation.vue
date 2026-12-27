<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import CopyValue from './CopyValue.vue'
import Hint from './Hint.vue'
import Icon from './Icon.vue'
import Overlay from './Overlay.vue'
import Pager from './Pager.vue'
import { usePages } from './pagination'
import { setOpen, refreshOpen } from './openDifferences'
import { ApiError, errorMessage } from './api'
import {
  actionDescription,
  actionLabel,
  availableActions,
  diffStatusLabel,
  fetchDifferences,
  formatMetricValue,
  metricLabels,
  newActionOperationId,
  ruleLabel,
  scanReconciliation,
  submitReconAction,
  type Difference,
  type ReconActionType,
} from './reconciliation'

const query = useRoute().query
const statusFilter = ref(query.status === 'OPEN' ? 'OPEN' : '')
const rule = ref(String(query.rule || ''))
const diffs = ref<Difference[]>([])
const loading = ref(true)
const error = ref('')

const scanDate = ref('')
const scanning = ref(false)
const scanNotice = ref('')
const scanError = ref('')

const activeDiff = ref<Difference>()
const activeActionType = ref<ReconActionType>()
const pendingOperationId = ref('')
const actionReason = ref('')
const inputTokens = ref<number | ''>('')
const outputTokens = ref<number | ''>('')
const submitting = ref(false)
const actionError = ref('')
const actionNotice = ref('')

const visibleDiffs = computed(() => rule.value ? diffs.value.filter(item => item.rule === rule.value) : diffs.value)
const { page, size, rows, region, changePage } = usePages(visibleDiffs)

const openCount = computed(() => visibleDiffs.value.filter(item => item.status === 'OPEN').length)
const resolvedCount = computed(() => visibleDiffs.value.filter(item => item.status === 'RESOLVED').length)

// 优先突出待处理差异，已解决项使用中性标记。
function statusBadgeClass(status: string) {
  return status === 'RESOLVED' ? 'badge badge-neutral' : 'badge badge-danger'
}

// 加载差异并同步导航待办数量，已解决列表不含未处理记录。
async function loadDifferences() {
  loading.value = true
  error.value = ''
  try {
    diffs.value = await fetchDifferences(statusFilter.value)
    if (statusFilter.value === 'RESOLVED') void refreshOpen()
    else setOpen(diffs.value)
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    loading.value = false
  }
}

// 手动触发一次全量或指定入账日的对账扫描并刷新列表。
async function runScan() {
  if (scanning.value) return
  scanning.value = true
  scanError.value = ''
  scanNotice.value = ''
  try {
    const latest = await scanReconciliation(scanDate.value)
    const open = latest.filter(item => item.status === 'OPEN').length
    scanNotice.value = scanDate.value
      ? `已完成 ${scanDate.value} 对账扫描，当前待处理差异 ${open} 条。`
      : `已完成全量对账扫描，当前待处理差异 ${open} 条。`
    setOpen(latest)
    if (statusFilter.value) {
      await loadDifferences()
    } else {
      diffs.value = latest
      error.value = ''
    }
  } catch (failure) {
    scanError.value = errorMessage(failure)
  } finally {
    scanning.value = false
  }
}

// 打开差异处理面板，重置上次用量、核验原因和操作号。
function openAction(diff: Difference, type: ReconActionType) {
  inputTokens.value = ''
  outputTokens.value = ''
  activeDiff.value = diff
  activeActionType.value = type
  pendingOperationId.value = ''
  actionReason.value = ''
  actionError.value = ''
  actionNotice.value = ''
}

// 关闭差异处理面板并清除暂存的待重试操作号。
function closeAction() {
  activeDiff.value = undefined
  activeActionType.value = undefined
  pendingOperationId.value = ''
  actionReason.value = ''
  actionError.value = ''
}

// 仅在补录时提交用量，网络异常时保留原操作号以便幂等重试。
async function submitAction() {
  if (!activeDiff.value || !activeActionType.value || submitting.value) return
  const reason = actionReason.value.trim()
  if (!reason) {
    actionError.value = '请输入处理原因。'
    return
  }
  actionError.value = ''
  actionNotice.value = ''
  if (!pendingOperationId.value) {
    pendingOperationId.value = newActionOperationId(activeActionType.value)
  }
  const opId = pendingOperationId.value
  const diffId = activeDiff.value.id
  const type = activeActionType.value

  submitting.value = true
  try {
    const usage = type === 'CONFIRM_USAGE'
      ? { inputTokens: Number(inputTokens.value), outputTokens: Number(outputTokens.value) } : {}
    const updated = await submitReconAction(diffId, { type, operationId: opId, reason, ...usage })
    actionNotice.value = `已完成“${actionLabel(type)}”，当前状态：${diffStatusLabel(updated.status)}（操作号 ${opId}）。`
    closeAction()
    await loadDifferences()
  } catch (failure) {
    if (failure instanceof ApiError && (failure.status === 400 || failure.status === 404 || failure.status === 409)) {
      pendingOperationId.value = ''
      actionError.value = failure.message
    } else {
      actionError.value = `暂未收到处理回执，请沿用原操作号重试（${errorMessage(failure)}）。`
    }
  } finally {
    submitting.value = false
  }
}

// 打开页面时根据工作台入口恢复待办筛选。
onMounted(() => {
  void loadDifferences()
})
</script>

<template>
  <header class="page-title panel-heading">
    <h1>对账待办</h1>
    <button class="secondary" type="button" :disabled="loading || scanning" @click="loadDifferences">
      <Icon name="refresh" :size="16" />刷新列表
    </button>
  </header>

  <div class="quota-sections">
    <section class="panel" aria-labelledby="recon-scan-heading">
      <div class="panel-heading quota-heading">
        <h2 id="recon-scan-heading">对账总览与扫描</h2>
      </div>

      <dl v-if="!loading && !error" class="balance-summary metric-strip">
        <div class="balance-available">
          <dt>待处理差异</dt>
          <dd :class="{ outstanding: openCount }"><strong>{{ openCount }}</strong></dd>
        </div>
        <div>
          <dt>已解决差异</dt>
          <dd><strong>{{ resolvedCount }}</strong></dd>
        </div>
        <div>
          <dt>当前列表总数</dt>
          <dd><strong>{{ visibleDiffs.length }}</strong></dd>
        </div>
      </dl>

      <form class="recon-toolbar form-surface" @submit.prevent="runScan">
        <div class="ledger-filter-field">
          <label for="recon-status">状态筛选</label>
          <select id="recon-status" v-model="statusFilter" :disabled="loading || scanning" @change="loadDifferences">
            <option value="">全部状态</option>
            <option value="OPEN">待处理</option>
            <option value="RESOLVED">已解决</option>
          </select>
        </div>
        <label>指定入账日扫描（留空则全量）
          <input v-model="scanDate" type="date" :disabled="scanning">
        </label>
        <div class="ledger-actions">
          <button :disabled="scanning || loading">{{ scanning ? '正在扫描…' : '立即对账' }}</button>
          <Hint text="核对通过且无阻断差异的草稿日账单会在扫描后自动发布为正式账单。" />
        </div>
      </form>
      <p v-if="scanError" class="error sub-note" role="alert">{{ scanError }}</p>
      <div v-if="scanNotice" class="grant-receipt" role="status">
        <strong>扫描完成</strong>
        <span>{{ scanNotice }}</span>
      </div>
      <div v-if="actionNotice" class="grant-receipt" role="status">
        <strong>处理完成</strong>
        <span>{{ actionNotice }}</span>
      </div>
    </section>

    <Overlay v-if="activeDiff && activeActionType" :title="actionLabel(activeActionType)" :locked="submitting || !!pendingOperationId" @close="closeAction">
      <h2>{{ ruleLabel(activeDiff.rule) }}</h2>
      <p class="muted">{{ actionDescription(activeActionType, activeDiff) }}</p>
      <p class="muted field-hint">
        差异编号 <code>{{ activeDiff.id }}</code><br>
        {{ metricLabels(activeDiff.rule).expected }} {{ formatMetricValue(activeDiff.expected) }}，
        {{ metricLabels(activeDiff.rule).actual }} {{ formatMetricValue(activeDiff.actual) }}
      </p>
      <form class="grant-form sub-note" @submit.prevent="submitAction">
        <template v-if="activeActionType === 'CONFIRM_USAGE'">
          <label>输入 Token
            <input v-model.number="inputTokens" type="number" required min="1" max="2147483647" step="1"
              :readonly="!!pendingOperationId || submitting">
          </label>
          <label>输出 Token
            <input v-model.number="outputTokens" type="number" required min="0" max="2147483647" step="1"
              :readonly="!!pendingOperationId || submitting">
          </label>
        </template>
        <label>处理原因与核查结论
          <textarea
            v-model="actionReason"
            maxlength="255"
            rows="2"
            :readonly="!!pendingOperationId || submitting"
            placeholder="请记录核对依据或审批结论"
            required
          ></textarea>
        </label>
        <p v-if="actionError" class="error" role="alert">{{ actionError }}</p>
        <p v-else-if="pendingOperationId && !submitting" class="muted">
          将沿用原操作号 <code>{{ pendingOperationId }}</code> 幂等重试。
        </p>
        <div class="ledger-actions">
          <button :disabled="submitting">
            {{ submitting ? '正在提交…' : pendingOperationId ? '重试提交' : `确认${actionLabel(activeActionType)}` }}
          </button>
          <button class="secondary" type="button" :disabled="submitting" @click="closeAction">取消</button>
        </div>
      </form>
    </Overlay>

    <section class="panel" aria-labelledby="recon-list-heading">
      <div class="panel-heading">
        <h2 id="recon-list-heading">差异待办列表</h2>
        <button v-if="rule" class="quiet" @click="rule = ''">{{ ruleLabel(rule) }}，清除规则筛选</button>
      </div>
      <p v-if="diffs.length >= 200" class="muted field-hint">当前状态最多展示 200 条差异，待处理项优先。</p>
      <div aria-live="polite">
        <p v-if="loading" class="muted">正在加载对账差异…</p>
        <p v-else-if="error" class="error" role="alert">对账差异加载失败。{{ error }}</p>
        <p v-else-if="!visibleDiffs.length" class="empty">当前条件下没有对账差异。可切换状态或重新扫描。</p>
        <div v-else ref="region" class="table-wrap ledger-table" tabindex="0" role="region" aria-label="差异待办列表">
          <table class="records" aria-label="差异待办列表">
            <thead>
              <tr>
                <th scope="col">规则</th>
                <th scope="col">状态</th>
                <th class="num" scope="col">期望值</th>
                <th class="num" scope="col">实际值</th>
                <th scope="col">关联证据</th>
                <th scope="col">处理动作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="diff in rows"
                :key="diff.id"
                :class="{ 'row-selected': activeDiff?.id === diff.id }"
              >
                <td data-label="规则"><strong>{{ ruleLabel(diff.rule) }}</strong></td>
                <td data-label="状态"><span :class="statusBadgeClass(diff.status)">{{ diffStatusLabel(diff.status) }}</span></td>
                <td :data-label="metricLabels(diff.rule).expected" class="ledger-points">
                  <small v-if="diff.rule === 'OVER_CAP_CHARGE'">{{ metricLabels(diff.rule).expected }}</small>
                  {{ formatMetricValue(diff.expected) }}
                </td>
                <td :data-label="metricLabels(diff.rule).actual" class="ledger-points" :class="{ actual: diff.status === 'OPEN' }">
                  <small v-if="diff.rule === 'OVER_CAP_CHARGE'">{{ metricLabels(diff.rule).actual }}</small>
                  {{ formatMetricValue(diff.actual) }}
                </td>
                <td data-label="关联证据" class="evidence-col">
                  <div class="evidence-list">
                    <CopyValue v-for="(eid, index) in diff.evidenceIds" :key="index" :value="eid" label="证据编号" compact />
                  </div>
                </td>
                <td data-label="处理动作">
                  <div v-if="availableActions(diff).length" class="ledger-actions">
                    <button
                      v-for="actionType in availableActions(diff)"
                      :key="actionType"
                      :class="actionType === 'RECHECK' ? 'quiet' : 'secondary'"
                      type="button"
                      @click="openAction(diff, actionType)"
                    >
                      {{ actionLabel(actionType) }}
                    </button>
                  </div>
                  <span v-else class="muted">已处理</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <Pager v-if="!loading && !error" :page="page" :size="size" :total="visibleDiffs.length" @change="changePage" />
      </div>
    </section>
  </div>
</template>

<style scoped>
.outstanding { color: var(--danger); }
.balance-summary dd { font-size: min(2rem, var(--metric-size)); }
.actual { font-weight: 600; }
.ledger-points small { display: block; color: var(--muted); font-size: .75rem; font-weight: 400; }
.records .ledger-actions { gap: .5rem; }
.records button:is(.secondary, .quiet) { padding: .4375rem .625rem; font-size: .8125rem; }
@container (min-width: 716px) {
  .evidence-col { width: 27%; }
  td:first-child, td:nth-child(4) { width: 14%; }
  td:nth-child(2) { width: 10%; }
  td:nth-child(3) { width: 11%; }
}
@container (max-width: 715px) {
  .ledger-points small { display: none; }
  .evidence-list { justify-content: flex-end; max-width: 100%; }
}
</style>
