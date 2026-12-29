<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { yuan } from './analysis'
import { errorMessage } from './api'
import { formatShanghaiTime } from './billing'
import { acknowledgeAlert, fetchAlerts, setUnreadBudgetAlerts, type AlertFilter, type AlertPage } from './costBudget'
import BudgetAlertDetail from './BudgetAlertDetail.vue'
import MessageDeliveries from './MessageDeliveries.vue'
import Pager from './Pager.vue'
import { useSelection } from './useSelection'

const props = defineProps<{ refresh: number; appId: string }>()
const emit = defineEmits<{ day: [date: string, appId: string | null] }>()
const selection = useSelection()
const active = ref<AlertFilter>('all')
const selected = ref('')
const deliveries = ref(false)
const empty = { all: '暂无预警记录。', unread: '所有预警均已读。', unresolved: '没有待处理的预警。' }
const alerts = ref<AlertPage>()
const loading = ref(false)
const pending = ref('')
const error = ref('')
let request: AbortController | undefined
let disposed = false

// 按预算范围刷新预警，导航始终使用团队未读数。
async function load(page = 1) {
  if (disposed) return
  request?.abort()
  request = new AbortController()
  const { signal } = request
  error.value = ''
  loading.value = true
  try {
    const result = await fetchAlerts(active.value, page, signal, props.appId)
    if (signal.aborted) return
    if (!result.records.length && page > 1) {
      await load(Math.max(1, Math.ceil(result.total / result.pageSize)))
      return
    }
    alerts.value = result
    setUnreadBudgetAlerts(result.globalUnread)
  } catch (failure) {
    if (!signal.aborted) error.value = errorMessage(failure)
  } finally { if (!signal.aborted) loading.value = false }
}

// 修改阅读或处理状态筛选时回到第一页。
function filter(next: AlertFilter) {
  if (next === active.value) return
  active.value = next
  alerts.value = undefined
  void load()
}

// 确认成功后以服务器最新未读数为准，自动处理最后一页变空的情况。
async function markRead(id: string) {
  if (pending.value) return
  pending.value = id
  try {
    await acknowledgeAlert(id)
    await load(alerts.value?.page)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { pending.value = '' }
}

// 同一预算范围内切换日期保留筛选，检查和保存后主动刷新。
watch(() => props.refresh, () => { if (!pending.value) void load(alerts.value?.page) }, { immediate: true })
// 离开页面时释放请求，禁止迟到回包改动其他会话的角标。
onBeforeUnmount(() => { disposed = true; request?.abort() })
</script>

<template>
  <section aria-labelledby="alerts-title" class="alerts">
    <div class="panel-heading">
      <h2 id="alerts-title">{{ appId ? '当前应用预警' : '全部预警记录' }} <span v-if="alerts" class="muted" aria-live="polite">{{ alerts.unread }} 条未读　{{ alerts.unresolved }} 条待处理</span></h2>
      <div class="ledger-actions">
        <div ref="selection" class="selection segmented" aria-label="预警筛选" role="group">
          <button :aria-pressed="active === 'all'" @click="filter('all')">全部</button>
          <button :aria-pressed="active === 'unread'" @click="filter('unread')">仅未读</button>
          <button :aria-pressed="active === 'unresolved'" @click="filter('unresolved')">待处理</button>
        </div>
        <button class="quiet" @click="deliveries = true">投递记录</button>
      </div>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }} <button class="quiet" @click="load()">重试</button></p>
    <p v-if="!alerts && loading" class="muted" role="status">正在加载预警…</p>
    <template v-else-if="alerts">
      <p v-if="!alerts.records.length" class="empty">{{ empty[active] }}</p>
      <template v-else>
        <div role="region" aria-label="成本预警记录" class="table-wrap" tabindex="0" :aria-busy="loading">
          <table class="records">
            <thead><tr>
              <th>费用日期</th><th>预警类型</th><th>费用依据</th><th class="num">触发金额 / 日预算</th>
              <th>触发时间（上海）</th><th class="num">阅读状态</th><th class="num">处置</th>
            </tr></thead>
            <tbody>
              <tr v-for="row in alerts.records" :key="row.id">
                <td data-label="费用日期"><button class="link-button" @click="emit('day', row.date, row.appId)">{{ row.date }}</button></td>
                <td data-label="预警类型">
                  <span v-if="row.level === 'LIMIT'" class="badge badge-danger">预算已用尽</span>
                  <span v-else class="badge badge-warning">达到 {{ row.thresholdPercent }}%</span>
                </td>
                <td data-label="费用依据">
                  <div>{{ row.basis === 'ESTIMATED' ? '本地估算' : '账单确认 V' + row.billVersion }}
                    <small v-if="!appId" class="muted" :title="row.appId ?? undefined">{{ row.appName || row.appId || '共享预算' }}</small>
                  </div>
                </td>
                <td data-label="触发金额 / 日预算" class="num"><div>{{ yuan(row.amountCny) }}<br><span class="muted">{{ yuan(row.dailyCny) }} · V{{ row.budgetVersion }}</span></div></td>
                <td data-label="触发时间（上海）">{{ formatShanghaiTime(row.triggeredAt) }}</td>
                <td data-label="阅读状态" class="num">
                  <span v-if="row.acknowledgedAt" class="muted">{{ row.acknowledgedBy }} 已读</span>
                  <button v-else class="quiet" :disabled="!!pending" @click="markRead(row.id)">{{ pending === row.id ? '处理中…' : '标为已读' }}</button>
                </td>
                <td data-label="处置" class="num">
                  <button class="link-button" :disabled="!!pending" @click="selected = row.id">
                    {{ row.resolvedAt ? '查看记录' : '核查处理' }}
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <Pager :total="alerts.total" :page="alerts.page" :size="alerts.pageSize" @change="load" />
        <p class="muted field-hint">标为已读后仍需处理。核查时可查看触发依据，点击费用日期可查看当天最新数据。</p>
      </template>
    </template>
    <BudgetAlertDetail v-if="selected" :id="selected" @close="selected = ''" @changed="load(alerts?.page)" />
    <MessageDeliveries v-if="deliveries" :app-id="appId" @close="deliveries = false" @changed="load(alerts?.page)" />
  </section>
</template>

<style scoped>
.alerts { margin-top: 1.8rem; }
h2 span { margin-left: .45rem; font-size: .8rem; font-weight: 400; }
td { font-size: .84rem; }
small { display: block; font-size: .78rem; }
.empty { border-block: 1px solid var(--line); }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th:first-child, th:nth-child(2) { width: 14%; }
  th:nth-child(4) { width: 19%; }
  th:nth-child(5) { width: 18%; }
  th:nth-child(6) { width: 13%; }
  th:last-child { width: 10%; }
}
@container (716px <= width < 920px) {
  th, td { padding-inline: .35rem; }
}
</style>
