<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { yuan } from './analysis'
import { errorMessage } from './api'
import { formatShanghaiTime } from './billing'
import { acknowledgeAlert, fetchAlerts, setUnreadBudgetAlerts, type AlertPage } from './costBudget'
import Pager from './Pager.vue'
import { useSelection } from './useSelection'

const props = defineProps<{ refresh: number }>()
const emit = defineEmits<{ day: [date: string] }>()
const selection = useSelection()
const unreadOnly = ref(false)
const alerts = ref<AlertPage>()
const loading = ref(false)
const pending = ref('')
const error = ref('')
let request: AbortController | undefined
let disposed = false

// 刷新通知和导航数量，忽略切换阅读状态之前的回包。
async function load(page = 1) {
  if (disposed) return
  request?.abort()
  request = new AbortController()
  const { signal } = request
  error.value = ''
  loading.value = true
  try {
    const result = await fetchAlerts(unreadOnly.value, page, signal)
    if (signal.aborted) return
    if (!result.records.length && page > 1) {
      await load(Math.max(1, Math.ceil(result.total / result.pageSize)))
      return
    }
    alerts.value = result
    setUnreadBudgetAlerts(result.unread)
  } catch (failure) {
    if (!signal.aborted) error.value = errorMessage(failure)
  } finally { if (!signal.aborted) loading.value = false }
}

// 修改筛选时从第一页开始，不沿用另一种筛选的列表。
function filter(unread: boolean) {
  if (unread === unreadOnly.value) return
  unreadOnly.value = unread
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

// 切换日期不影响全局通知列表，检查和保存后主动刷新。
watch(() => props.refresh, () => { if (!pending.value) void load(alerts.value?.page) }, { immediate: true })
// 离开页面时释放请求，禁止迟到回包改动其他会话的角标。
onBeforeUnmount(() => { disposed = true; request?.abort() })
</script>

<template>
  <section aria-labelledby="alerts-title" class="alerts">
    <div class="panel-heading">
      <h2 id="alerts-title">预警记录 <span v-if="alerts" class="muted">{{ alerts.unread }} 条未读</span></h2>
      <div ref="selection" class="selection segmented" aria-label="阅读状态" role="group">
        <button :aria-pressed="!unreadOnly" @click="filter(false)">全部</button>
        <button :aria-pressed="unreadOnly" @click="filter(true)">仅未读</button>
      </div>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }} <button class="quiet" @click="load()">重试</button></p>
    <p v-if="!alerts && loading" class="muted" role="status">正在加载预警…</p>
    <template v-else-if="alerts">
      <p v-if="!alerts.records.length" class="empty">{{ unreadOnly ? '所有预警均已读。' : '暂无预警记录。' }}</p>
      <template v-else>
        <div role="region" aria-label="成本预警记录" class="table-wrap" tabindex="0" :aria-busy="loading">
          <table class="records">
            <thead><tr>
              <th>费用日期</th><th>预警类型</th><th>费用依据</th><th class="num">触发金额 / 日预算</th>
              <th>触发时间（上海）</th><th class="num">阅读状态</th>
            </tr></thead>
            <tbody>
              <tr v-for="row in alerts.records" :key="row.id">
                <td data-label="费用日期"><button class="link-button" @click="emit('day', row.date)">{{ row.date }}</button></td>
                <td data-label="预警类型">
                  <span v-if="row.level === 'LIMIT'" class="badge badge-danger">预算已用尽</span>
                  <span v-else class="badge badge-warning">达到 {{ row.thresholdPercent }}%</span>
                </td>
                <td data-label="费用依据">{{ row.basis === 'ESTIMATED' ? '本地估算' : '账单确认 V' + row.billVersion }}</td>
                <td data-label="触发金额 / 日预算" class="num"><div>{{ yuan(row.amountCny) }}<br><span class="muted">{{ yuan(row.dailyCny) }} · V{{ row.budgetVersion }}</span></div></td>
                <td data-label="触发时间（上海）">{{ formatShanghaiTime(row.triggeredAt) }}</td>
                <td data-label="阅读状态" class="num">
                  <div v-if="row.acknowledgedAt" class="muted">{{ row.acknowledgedBy }} 已读<br><small>{{ formatShanghaiTime(row.acknowledgedAt) }}</small></div>
                  <button v-else class="quiet" :disabled="!!pending" @click="markRead(row.id)">{{ pending === row.id ? '处理中…' : '标为已读' }}</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <Pager :total="alerts.total" :page="alerts.page" :size="alerts.pageSize" @change="load" />
        <p class="muted field-hint">记录保留触发时的金额和预算版本。点击费用日期可查看当天最新数据。</p>
      </template>
    </template>
  </section>
</template>

<style scoped>
.alerts { margin-top: 1.8rem; }
h2 span { margin-left: .45rem; font-size: .8rem; font-weight: 400; }
td { font-size: .84rem; }
.empty { border-block: 1px solid var(--line); }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th:first-child { width: 7rem; }
  th:nth-child(2) { width: 8rem; }
  th:nth-child(4) { width: 22%; }
  th:nth-child(5) { width: 21%; }
  th:last-child { width: 8rem; }
}
</style>
