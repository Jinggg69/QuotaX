<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, errorMessage } from './api'
import { formatShanghaiTime } from './billing'
import { deliveryError, fetchMonitor, waitingTime, type DeliveryFilter, type DeliveryMonitor } from './messages'
import { useSelection } from './useSelection'
import Hint from './Hint.vue'
import Icon from './Icon.vue'
import MessageDeliveries from './MessageDeliveries.vue'
import MessageTrend from './MessageTrend.vue'

const route = useRoute()
const router = useRouter()
const periods = useSelection()
const days = ref(7)
const appId = ref('')
const apps = ref<{ id: string; name: string }[]>([])
const report = ref<DeliveryMonitor>()
const failed = computed(() => report.value?.failures.reduce((sum, row) => sum + row.count, 0) ?? 0)
const records = ref<DeliveryFilter | null>(route.query.status === 'FAILED' ? 'FAILED' : null)
const loading = ref(false)
const error = ref('')
const optionError = ref(false)
const options = new AbortController()
let request: AbortController | undefined
let timer: number

// 应用列表独立加载，名称暂不可用时仍可查看全团队的监控。
async function loadApps() {
  optionError.value = false
  try {
    apps.value = await api('/apps', { signal: options.signal })
  } catch {
    if (!options.signal.aborted) optionError.value = true
  }
}

// 丢弃过期查询，刷新失败时保留同范围的上次快照和实际趋势区间。
async function load(range = days.value) {
  request?.abort()
  request = new AbortController()
  const { signal } = request
  loading.value = true
  error.value = ''
  try {
    const data = await fetchMonitor(appId.value, range, signal)
    if (signal.aborted) return
    report.value = data
    days.value = range
  } catch (failure) {
    if (!signal.aborted) error.value = errorMessage(failure)
  } finally {
    if (!signal.aborted) loading.value = false
  }
}

// 切换应用时立即移除旧范围的数字和操作入口。
function changeApp() {
  report.value = undefined
  void load()
}

// 返回监控时同步人工重试的结果，刷新页面不再自动打开工作台带来的筛选。
function closeRecords() {
  records.value = null
  if (route.query.status) void router.replace({ path: route.path })
  void load()
}

// 仅在页面可见且未打开投递记录时自动刷新。
function poll() {
  if (!document.hidden && records.value === null && !loading.value && report.value?.enabled) void load()
}

// 加载应用和监控，切回浏览器时立即更新积压情况。
onMounted(() => {
  void loadApps()
  void load()
  timer = window.setInterval(poll, 30000)
  document.addEventListener('visibilitychange', poll)
})

// 离开监控页时停止轮询和未完成的只读请求。
onBeforeUnmount(() => {
  window.clearInterval(timer)
  document.removeEventListener('visibilitychange', poll)
  request?.abort()
  options.abort()
})
</script>

<template>
  <header class="page-title panel-heading">
    <div class="heading-inline">
      <h1>消息投递监控</h1>
      <span v-if="report?.enabled" class="muted">{{ report.transport?.toLowerCase() === 'rocketmq' ? 'RocketMQ 投递' : '本地投递' }}</span>
    </div>
    <div class="ledger-actions">
      <select v-model="appId" aria-label="监控范围" @change="changeApp">
        <option value="">全部应用与共享预算</option>
        <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
      </select>
      <button class="secondary" :disabled="loading" @click="load()"><Icon name="refresh" :size="16" />刷新</button>
      <button @click="records = ''">投递记录</button>
    </div>
  </header>
  <p v-if="optionError" class="warning" role="alert">
    应用列表加载失败。<button class="quiet" @click="loadApps">重新加载应用</button>
  </p>
  <p v-if="error" class="error" role="alert">{{ error }} {{ report ? '当前显示上次查询结果。' : '' }}请刷新重试。</p>
  <p v-if="!report && loading" class="muted" role="status">正在加载投递监控…</p>
  <template v-if="report">
    <p v-if="!report.enabled" class="status">异步通知已关闭，当前仅展示历史记录。</p>
    <section aria-label="当前投递情况" :aria-busy="loading">
      <div class="panel-heading">
        <h2>当前状态 <span class="muted">全部日期</span></h2>
        <span class="muted">更新于 {{ formatShanghaiTime(report.asOf) }}（上海）</span>
      </div>
      <div class="metric-strip metrics">
        <div>
          <span>积压消息（条）</span>
          <b>{{ (report.backlog.pending + report.backlog.processing).toLocaleString('zh-CN') }}</b>
          <small>待投递 {{ report.backlog.pending.toLocaleString('zh-CN') }}　处理中 {{ report.backlog.processing.toLocaleString('zh-CN') }}</small>
        </div>
        <div>
          <span>最长等待</span>
          <b class="duration">{{ waitingTime(report.backlog.oldestAt, report.asOf) }}</b>
          <small>{{ report.backlog.oldestAt ? formatShanghaiTime(report.backlog.oldestAt) + ' 入队' : '暂无积压' }}</small>
        </div>
        <div>
          <span>已超时（条）<Hint label="超时统计规则"
            :text="'超过计划投递时间 ' + report.pendingGraceSeconds + ' 秒仍在等待，或领取后已过处理期限。正常等待重试不计入超时。'" /></span>
          <b :class="{ late: report.backlog.overdue }">{{ report.backlog.overdue.toLocaleString('zh-CN') }}</b>
          <button v-if="report.backlog.overdue" class="link-button" @click="records = 'OVERDUE'">查看超时记录</button>
          <small v-else>暂无超时</small>
        </div>
        <div>
          <span>投递失败（条）</span>
          <b :class="{ failed }">{{ failed.toLocaleString('zh-CN') }}</b>
          <button v-if="failed" class="link-button" @click="records = 'FAILED'">查看失败记录</button>
          <small v-else>暂无失败</small>
        </div>
      </div>
    </section>
    <div class="analysis">
      <section class="panel" aria-label="投递趋势" :aria-busy="loading">
        <div class="panel-heading">
          <h2>投递趋势 <span class="muted">按上海入队日</span></h2>
          <div ref="periods" class="segmented selection" role="group" aria-label="趋势区间">
            <button v-for="range in [7, 30]" :key="range" :aria-pressed="days === range"
              @click="load(range)">近 {{ range }} 天</button>
          </div>
        </div>
        <MessageTrend :trend="report.trend" />
      </section>
      <section class="panel reasons" aria-labelledby="failure-heading">
        <div class="panel-heading">
          <h2 id="failure-heading">当前失败原因 <span class="muted">全部日期</span></h2>
          <span v-if="failed" class="muted">共 {{ failed.toLocaleString('zh-CN') }} 条</span>
        </div>
        <ol v-if="failed">
          <li v-for="row in report.failures" :key="row.code">
            <span>{{ deliveryError(row.code) }}</span>
            <strong>{{ row.count.toLocaleString('zh-CN') }} 条</strong>
            <span class="track"><span :style="{ width: row.count / failed * 100 + '%' }" /></span>
          </li>
        </ol>
        <p v-else class="muted">当前没有投递失败的消息。</p>
        <p v-if="failed" class="field-hint muted">每条消息按最后一次错误归类。重新排队后移出此列表。</p>
      </section>
    </div>
  </template>
  <MessageDeliveries v-if="records !== null" :app-id="appId" :initial-filter="records" @close="closeRecords" />
</template>

<style scoped>
select { width: 15rem; }
.muted, small, .metrics { font-size: .8125rem; }
h2 span { margin-left: .5rem; font-weight: 400; }
.metrics { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); row-gap: 1.3rem; color: var(--muted); }
.metrics > div { display: grid; gap: .35rem; justify-items: start; grid-template-rows: auto 1fr auto; padding-right: .75rem; }
.metrics > div + div { border-left: 1px solid var(--line); padding-left: clamp(.9rem, 2vw, 2rem); }
.metrics b { color: var(--text); font-size: var(--metric-size); line-height: 1.2; align-self: center; overflow-wrap: anywhere; }
.metrics .duration { font-size: 1.55rem; }
.metrics .failed { color: var(--danger); }
.metrics .late { color: var(--warning); }
.metrics button { padding: 0; border: 0; }
.analysis { display: grid; grid-template-columns: minmax(0, 1.9fr) minmax(17rem, 1fr); gap: 2.25rem; margin-top: 2rem; }
.reasons { border-left: 1px solid var(--line); padding-left: 2rem; }
.reasons .panel-heading { min-height: 2.15rem; }
ol { list-style: none; padding: 0; margin: 0 0 1.25rem; }
li { display: grid; grid-template-columns: 1fr auto; gap: .35rem .75rem; margin-bottom: 1rem; }
.track { grid-column: 1 / -1; height: 3px; background: var(--selected); }
.track span { display: block; min-width: 2px; height: 100%; background: var(--subtle); }
@media (max-width: 1050px) {
  .analysis { grid-template-columns: minmax(0, 1fr); gap: 1.5rem; }
  .reasons { border: 0; border-top: 1px solid var(--line-strong); padding: 1.25rem 0 0; }
  .metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .metrics > div:nth-child(3) { padding-left: 0; border: 0; }
}
@media (max-width: 520px) {
  .ledger-actions, select { width: 100%; }
  .ledger-actions button { flex: 1; }
  .metrics .duration { font-size: 1.2rem; }
  .metrics > div:nth-child(even) { padding-right: 0; }
  .metrics small { font-size: .75rem; }
}
</style>
