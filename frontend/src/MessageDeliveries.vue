<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiError, errorMessage } from './api'
import { formatShanghaiTime } from './billing'
import { deliveryError, deliveryStates, fetchDeliveries, retryDelivery,
  type Delivery, type DeliveryPage, type DeliveryFilter } from './messages'
import BudgetAlertDetail from './BudgetAlertDetail.vue'
import CopyValue from './CopyValue.vue'
import Icon from './Icon.vue'
import Overlay from './Overlay.vue'
import Pager from './Pager.vue'
import SubmitButton from './SubmitButton.vue'
import { useSuccessFeedback } from './useSuccessFeedback'

const props = defineProps<{ appId: string; initialFilter?: DeliveryFilter }>()
const emit = defineEmits<{ close: []; changed: [] }>()
const status = ref<DeliveryFilter>(props.initialFilter ?? '')
const results = ref<DeliveryPage>()
const selected = ref('')
const target = ref<Delivery>()
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const notice = ref('')
const retryError = ref('')
const { succeeded, showSuccess } = useSuccessFeedback()
let request: AbortController | undefined
let disposed = false
let timer: number

// 丢弃切换筛选前的响应，重试导致末页清空时自动回到有效页。
async function load(page = 1) {
  if (disposed) return
  request?.abort()
  request = new AbortController()
  const { signal } = request
  loading.value = true
  error.value = ''
  try {
    const data = await fetchDeliveries(props.appId, status.value, page, signal)
    if (signal.aborted) return
    const last = Math.max(1, Math.ceil(data.total / data.pageSize))
    if (page > last) return await load(last)
    results.value = data
  } catch (failure) {
    if (!signal.aborted) error.value = errorMessage(failure)
  } finally {
    if (!signal.aborted) loading.value = false
  }
}

// 状态改变时立即移除上一组记录，避免误操作。
function filter() {
  results.value = undefined
  notice.value = retryError.value = ''
  void load()
}

// 主动刷新或翻页时移除上次操作的临时提示。
function refresh(page = results.value?.page) {
  notice.value = retryError.value = ''
  void load(page)
}

// 确认失败轮次后重新排队，冲突或网络中断时先核对最新状态。
async function retry() {
  const row = target.value
  if (!row || !results.value?.enabled || row.status !== 'FAILED' || saving.value || succeeded.value) return
  saving.value = true
  notice.value = retryError.value = ''
  try {
    await retryDelivery(row)
    showSuccess(() => {
      target.value = undefined
      notice.value = '消息已重新排队，送达结果以投递状态为准。'
      void load(results.value?.page)
    })
  } catch (failure) {
    target.value = undefined
    retryError.value = failure instanceof ApiError ? failure.message : '重试结果尚未确认，请核对最新投递状态。'
    void load(results.value?.page)
  } finally { saving.value = false }
}

// 只在可见且有未完成消息时刷新，不干扰确认和核查。
function poll() {
  if (document.hidden || loading.value || target.value || selected.value || !results.value?.enabled) return
  if (results.value.records.some(row => row.status !== 'SENT' && row.status !== 'FAILED')) {
    void load(results.value.page)
  }
}

// 打开抽屉后按当前预算范围加载记录。
onMounted(() => {
  void load()
  timer = window.setInterval(poll, 10000)
})
// 关闭时停止刷新并取消只读查询。
onBeforeUnmount(() => {
  disposed = true
  window.clearInterval(timer)
  request?.abort()
})
</script>

<template>
  <Overlay title="预警投递记录" kind="wide" @close="emit('close')">
    <div class="panel-heading">
      <div class="heading-inline">
        <strong>{{ appId ? '当前应用' : '全部应用与共享预算' }}</strong>
        <span v-if="results?.enabled" class="muted">{{ results.transport?.toLowerCase() === 'rocketmq' ? 'RocketMQ 投递' : '本地投递' }}</span>
        <span v-if="results?.failed" class="badge badge-danger">{{ results.failed }} 条失败</span>
      </div>
      <div class="ledger-actions">
        <select v-model="status" aria-label="投递状态" @change="filter">
          <option value="">全部状态</option>
          <option value="OVERDUE">已超时</option>
          <option v-for="(name, state) in deliveryStates" :key="state" :value="state">{{ name }}</option>
        </select>
        <button class="secondary" :disabled="loading" @click="refresh()">
          <Icon name="refresh" :size="16" />刷新
        </button>
      </div>
    </div>
    <p v-if="results && !results.enabled" class="status">异步通知已关闭。站内预警照常生成，历史投递记录仅供查询。</p>
    <p v-if="notice" class="status" role="status">{{ notice }}</p>
    <p v-if="retryError" class="error" role="alert">{{ retryError }}</p>
    <p v-if="error" class="error" role="alert">{{ error }} 请刷新投递记录。</p>
    <p v-if="loading && !results" class="muted" role="status">正在加载投递记录…</p>
    <template v-if="results">
      <p v-if="!results.records.length" class="empty">{{ status ? '当前筛选下没有投递记录。' : '暂无投递记录。' }}</p>
      <template v-else>
        <div class="table-wrap" role="region" tabindex="0" aria-label="预警消息" :aria-busy="loading">
          <table class="records">
            <thead><tr>
              <th>费用日期 / 预算范围</th><th>投递状态 / 本轮尝试</th><th>更新时间（上海）</th>
              <th>人工重试 / 最近操作人</th><th class="num">操作</th>
            </tr></thead>
            <tbody>
              <tr v-for="row in results.records" :key="row.id">
                <td data-label="费用日期 / 预算范围">
                  <div>{{ row.date || '缺少预警记录' }}
                    <small v-if="row.date" class="muted" :title="row.appId || undefined">{{ row.appName || row.appId || '共享预算' }}</small>
                    <small v-if="row.date" class="muted">{{ row.basis === 'ESTIMATED' ? '估算费用' : '确认费用' }}{{ row.level === 'LIMIT' ? '已达上限' : '达到 ' + row.thresholdPercent + '%' }}</small>
                  </div>
                </td>
                <td data-label="投递状态 / 本轮尝试">
                  <div>
                    <span class="badge" :class="row.status === 'FAILED' ? 'badge-danger' : row.status === 'SENT' ? 'badge-success' : 'badge-neutral'">
                      {{ deliveryStates[row.status] }}
                    </span> <span class="muted">{{ row.attempts }}/{{ results.maxAttempts }} 次</span>
                    <small v-if="row.lastError" class="muted">{{ row.status === 'FAILED' ? '' : '上次' }}{{ deliveryError(row.lastError) }}</small>
                  </div>
                </td>
                <td data-label="更新时间（上海）">
                  <div>{{ formatShanghaiTime(row.updatedAt) }}
                    <small v-if="status === 'OVERDUE'" class="muted">入队时间<br>{{ formatShanghaiTime(row.createdAt) }}</small>
                    <small v-else-if="row.nextAttemptAt && row.attempts && results.enabled" class="muted">下次尝试<br>{{ formatShanghaiTime(row.nextAttemptAt) }}</small>
                    <small class="muted"><CopyValue :value="row.id" label="消息编号" compact /></small>
                  </div>
                </td>
                <td data-label="人工重试">
                  <div v-if="row.retriedAt">{{ row.retryCount }} 次　{{ row.retriedBy }}
                    <small class="muted">{{ formatShanghaiTime(row.retriedAt) }}</small>
                  </div>
                  <span v-else class="muted">无</span>
                </td>
                <td class="num" data-label="操作">
                  <div class="actions">
                    <button v-if="row.date" class="link-button" @click="selected = row.id">查看预警</button>
                    <button v-if="results.enabled && row.status === 'FAILED'" class="quiet" :disabled="!!error || loading"
                      @click="target = row">重试</button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <Pager :total="results.total" :page="results.page" :size="results.pageSize" @change="refresh" />
        <p class="muted field-hint">每轮最多尝试 {{ results.maxAttempts }} 次。已送达表示接收端已确认，与站内阅读状态无关。</p>
      </template>
    </template>
  </Overlay>
  <BudgetAlertDetail v-if="selected" :id="selected" @close="selected = ''" @changed="emit('changed')" />
  <Overlay v-if="target" title="重新投递预警" kind="confirm" :locked="saving || succeeded" @close="target = undefined">
    <form @submit.prevent="retry">
      <strong>{{ target.date }}　{{ target.appName || target.appId || '共享预算' }}</strong>
      <p class="muted field-hint">消息编号</p>
      <CopyValue :value="target.id" label="消息编号" />
      <p class="warning">请先确认接收端没有收到该消息。重试会沿用原编号，并最多再尝试 {{ results?.maxAttempts }} 次。</p>
      <div class="ledger-actions confirm-actions">
        <button type="button" class="secondary" :disabled="saving || succeeded" @click="target = undefined">取消</button>
        <SubmitButton :pending="saving" :success="succeeded" pending-label="提交中…" success-label="已排队">确认重试</SubmitButton>
      </div>
    </form>
  </Overlay>
</template>

<style scoped>
select { width: auto; }
small { display: block; font-size: .78rem; margin-top: .16rem; }
.actions, .confirm-actions { display: flex; gap: .45rem; align-items: center; justify-content: flex-end; }
.empty { border-block: 1px solid var(--line); }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th, td { padding-inline: .4rem; }
  td { font-size: .82rem; }
  th:nth-child(1) { width: 19%; }
  th:nth-child(2) { width: 20%; }
  th:nth-child(3) { width: 22%; }
  th:nth-child(5) { width: 8rem; }
  .actions { flex-wrap: wrap; }
}
</style>
