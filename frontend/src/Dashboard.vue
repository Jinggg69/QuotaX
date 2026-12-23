<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from './api'
import { relativeChange } from './analysis'
import { summarizeSpending, type Overview } from './overview'
import { formatPoints, type Balance } from './quota'
import { openDifferences, refreshOpen } from './openDifferences'
import { ruleLabel } from './reconciliation'
import { setQuotaBalance } from './quotaState'
import { useSelection } from './useSelection'
import { useCallCount } from './useCallCount'
import Hint from './Hint.vue'
import UsageTable from './UsageTable.vue'
import SpendingChart from './SpendingChart.vue'
import Icon from './Icon.vue'

const names = ref(new Map<string, string>())
const account = ref<Balance>()
const report = ref<Overview>()
const { displayed: callCount, counting } = useCallCount(report)
const refreshId = ref(0)
const errors = ref<string[]>([])
const loading = ref(false)
const range = ref(7)
const periods = useSelection()
const firstRun = computed(() => report.value && !report.value.recent.length && !report.value.spending.length)
const groups = computed(() => {
  const counts = new Map<string, number>()
  for (const item of openDifferences.value ?? []) counts.set(item.rule, (counts.get(item.rule) ?? 0) + 1)
  return Array.from(counts, ([rule, count]) => ({ rule, count }))
})
const hasUrgent = computed(() => (openDifferences.value?.length ?? 0) > 0 || (report.value?.pending ?? 0) > 0)

const summary = computed(() => report.value && summarizeSpending(report.value, range.value))
const todayChange = computed(() => {
  const days = summary.value?.days
  if (!days || days.length < 2) return
  const diff = relativeChange(days[days.length - 1].points.toString(), days[days.length - 2].points.toString())
  return diff === '—' ? undefined : diff
})
const wideAmounts = computed(() => [account.value?.available, account.value?.held, summary.value?.today]
  .some(value => String(value ?? '').length > 8))

// 手动刷新时重播图标，各模块独立读取，局部失败时空出对应指标。
async function load(manual = false) {
  if (manual) refreshId.value++
  loading.value = true
  errors.value = []
  const [quota, overview, apps] = await Promise.allSettled([
    api<Balance>('/quota'), api<Overview>('/overview'), api<{ id: string; name: string }[]>('/apps'), refreshOpen(),
  ])
  account.value = quota.status === 'fulfilled' ? quota.value : undefined
  if (account.value) setQuotaBalance(account.value)
  report.value = overview.status === 'fulfilled' ? overview.value : undefined
  if (apps.status === 'fulfilled') names.value = new Map(apps.value.map(app => [app.id, app.name]))
  if (quota.status === 'rejected') errors.value.push('无法读取余额。' + errorMessage(quota.reason))
  if (overview.status === 'rejected') errors.value.push('无法读取运营汇总。' + errorMessage(overview.reason))
  if (apps.status === 'rejected') errors.value.push('应用名称暂不可用，已保留应用编号。')
  loading.value = false
}

// 登录后读取余额、用量统计和对账待办。
onMounted(load)
</script>

<template>
  <header class="page-title panel-heading">
    <div class="heading-inline">
      <h1>工作台</h1>
      <span class="day" v-if="report"><Icon name="calendar" :size="15" />{{ report.today }} · 上海时间</span>
    </div>
    <div class="ledger-actions">
      <button class="secondary" :disabled="loading" aria-label="刷新工作台" @click="load(true)">
        <Icon :key="refreshId" :class="{ spinning: refreshId }" name="refresh" :size="16" /><span class="refresh">{{ loading ? '刷新中' : '刷新' }}</span>
      </button>
      <RouterLink class="grant" to="/quota"><Icon name="plus" :size="16" />发放额度</RouterLink>
    </div>
  </header>
  <p v-if="errors.length" class="error" role="alert">{{ errors.join(' ') }}</p>
  <p v-if="!openDifferences && !loading" class="warning">对账待办加载失败，请刷新工作台。</p>

  <div class="board" :aria-busy="loading">
    <div v-if="hasUrgent" class="urgent-banner" role="status">
      <Icon name="alert" :size="17" class="urgent-icon" />
      <div class="urgent-text">
        <template v-if="openDifferences?.length">
          <strong>{{ openDifferences.length >= 200 ? '200+' : openDifferences.length }} 条对账差异待处理</strong>
          <span v-if="groups.length" class="urgent-detail">（{{ groups.map(g => `${ruleLabel(g.rule)} ${g.count}`).join(' · ') }}）</span>
        </template>
        <span v-if="openDifferences?.length && report?.pending" class="urgent-sep">|</span>
        <template v-if="report?.pending">
          <strong>{{ report.pending.toLocaleString('zh-CN') }} 笔</strong>调用待核验
          <Hint text="待核验调用不一定已生成对账差异，可在「用量与流水」单独查看。" />
        </template>
      </div>
      <div class="urgent-actions">
        <RouterLink v-if="report?.pending" class="urgent-sub" to="/usage?tab=usage&status=PENDING_REVIEW">查看待核验</RouterLink>
        <RouterLink v-if="openDifferences?.length" class="urgent-link" to="/reconciliation?status=OPEN">
          去处理对账 <Icon name="arrow" :size="14" />
        </RouterLink>
      </div>
    </div>

    <section class="metrics" :class="{ wide: wideAmounts }" aria-label="核心指标">
      <RouterLink to="/quota">
        <span><Icon name="wallet" :size="16" />可用额度（点）</span>
        <b :style="{ '--digits': account?.available.length }">{{ account ? formatPoints(account.available) : '—' }}</b>
        <small>已冻结 {{ account ? formatPoints(account.held) : '—' }} 点</small>
      </RouterLink>
      <RouterLink to="/statements">
        <span><Icon name="trend" :size="16" />今日实扣（点）<Hint text="按结算入账日统计。" @click.prevent /></span>
        <b :style="{ '--digits': summary?.today.toString().length }">{{ summary ? formatPoints(summary.today) : '—' }}</b>
        <small>{{ todayChange ? '较昨日 ' + todayChange : '今日结算入账' }}</small>
      </RouterLink>
      <RouterLink :to="{ path: '/usage', query: { tab: 'usage', date: report?.today } }">
        <span><Icon name="call" :size="16" />今日调用（笔）<Hint text="按调用发起日统计。" @click.prevent /></span>
        <b aria-hidden="true" class="call-count" :class="{ counting }">{{ callCount?.toLocaleString('zh-CN') ?? '—' }}</b>
        <span class="sr-only" aria-live="polite">{{ report?.callsToday.toLocaleString('zh-CN') ?? '—' }}</span>
        <small>今日发起调用</small>
      </RouterLink>
      <RouterLink to="/usage?tab=usage&status=PENDING_REVIEW">
        <span><Icon name="clock" :size="16" />待核验（笔）</span>
        <b :class="{ pending: report?.pending }">{{ report?.pending.toLocaleString('zh-CN') ?? '—' }}</b>
        <small>全部日期 <Icon name="arrow" :size="14" /></small>
      </RouterLink>
    </section>

    <section v-if="firstRun" class="panel setup">
      <h2>开始第一次调用</h2>
      <p class="muted">调用结算后，这里会显示消费趋势、应用排行和最近调用。</p>
      <RouterLink to="/apps">
        <Icon name="key" />
        <div><strong>接入应用</strong><p>在「应用与 Key」登记应用，真实调用需要签发并保存密钥。</p></div>
        <Icon name="right" />
      </RouterLink>
      <RouterLink to="/quota">
        <Icon name="wallet" />
        <div><strong>准备共享额度</strong><p>所有应用使用同一个额度账户。发放前可预览可用点数。</p></div>
        <Icon name="right" />
      </RouterLink>
      <RouterLink to="/demo">
        <Icon name="call" />
        <div><strong>前往调用</strong><p>选择摘要或分类，核对预占点数后提交。</p></div>
        <Icon name="right" />
      </RouterLink>
    </section>

    <template v-else-if="summary">
      <section class="panel">
        <div class="panel-heading">
          <h2>额度消费趋势</h2>
          <div ref="periods" class="segmented selection" role="group" aria-label="消费统计区间">
            <button v-for="days in [7, 30]" :key="days" :aria-pressed="range === days"
              @click="range = days">近 {{ days }} 天</button>
          </div>
        </div>
        <p class="total">累计实扣 <strong>{{ formatPoints(summary.total) }}</strong> 点</p>
        <SpendingChart v-if="summary.total" :key="range" :days="summary.days" />
        <p v-else class="empty">近 {{ range }} 天暂无实扣记录。调用结算后，按入账日显示消费趋势。</p>
      </section>
      <section class="panel">
        <div class="panel-heading"><h2>应用消费排行</h2><span class="muted">近 {{ range }} 天 · 前 5 名（点）</span></div>
        <ol v-if="summary.ranking.length" class="ranking">
          <li v-for="(app, index) in summary.ranking" :key="app.id">
            <RouterLink :to="{ path: '/usage', query: { appId: app.id } }" :title="'查看 ' + (names.get(app.id) || app.id) + ' 全部流水'">
              <span class="index">{{ index + 1 }}</span>
              <span class="app">{{ names.get(app.id) || app.id }}</span>
              <strong>{{ formatPoints(app.points) }}</strong>
              <span class="track"><span :style="{ width: app.percent + '%' }"></span></span>
              <small>{{ app.percent }}%</small>
            </RouterLink>
          </li>
        </ol>
        <p v-else class="empty">暂无已结算的应用。</p>
      </section>
    </template>

    <section v-if="report && !firstRun" class="panel recent-panel">
      <div class="panel-heading">
        <h2>最近调用</h2>
        <RouterLink class="quota-link" to="/usage?tab=usage">查看全部 <Icon name="arrow" :size="15" /></RouterLink>
      </div>
      <UsageTable v-if="report.recent.length" :items="report.recent" :names="names" />
      <p v-else class="empty">暂无调用记录。<RouterLink class="quota-link" to="/demo">前往调用</RouterLink></p>
    </section>
  </div>
</template>

<style scoped>
.setup { grid-column: 1 / -1; }
.setup h2 { margin-bottom: .25rem; }
.setup > p { margin-bottom: 1.3rem; font-size: .85rem; }
.setup a { display: flex; align-items: center; gap: 1rem; padding: .95rem .2rem; border-top: 1px solid var(--line); text-decoration: none; }
.setup a > .icon:first-child { color: var(--data); }
.setup a > .icon:last-child { margin-left: auto; color: var(--subtle); }
.setup a p { font-size: .82rem; color: var(--muted); margin-top: .25rem; }
.day, .grant { display: flex; align-items: center; gap: .45rem; }
.day { margin-left: .75rem; color: var(--subtle); font-size: .82rem; }
.grant { padding: .5rem .95rem; color: white; background: var(--primary); text-decoration: none; border-radius: var(--radius); font-size: .875rem; }
.grant:hover { background: var(--primary-hover); color: white; }

.board { display: grid; grid-template-columns: minmax(0, 1.85fr) minmax(19rem, 1fr); gap: var(--gap); align-items: start; }

.urgent-banner {
  grid-column: 1 / -1; display: flex; align-items: center; flex-wrap: wrap; gap: .65rem .85rem;
  padding: .78rem 1rem; border-radius: var(--radius);
  background: var(--warning-soft); border: 1px solid #f0dca8; border-left: 3px solid var(--warning-border);
  color: #5c3a0a; font-size: .87rem;
}
.urgent-icon { color: var(--warning); }
.urgent-text { display: flex; align-items: center; flex-wrap: wrap; gap: .15rem; }
.urgent-text strong { font-weight: 600; color: #472b05; }
.urgent-detail { color: #6e4812; }
.urgent-sep { opacity: .45; margin-inline: .45rem; }
.urgent-actions { margin-left: auto; display: inline-flex; align-items: center; gap: .85rem; }
.urgent-sub { color: #7a5219; font-size: .83rem; text-decoration: none; }
.urgent-sub:hover { color: #472b05; text-decoration: underline; }
.urgent-link {
  display: inline-flex; align-items: center; gap: .25rem;
  padding: .28rem .68rem; border-radius: 5px;
  background: #fffbf0; border: 1px solid #e6cb85; color: #5c3a0a;
  font-size: .84rem; font-weight: 600; text-decoration: none;
}
.urgent-link:hover { background: #fff6dc; color: #472b05; }

.metrics {
  grid-column: 1 / -1; display: grid; grid-template-columns: repeat(4, minmax(0, 1fr));
  padding: .25rem 0 1.4rem; border-bottom: 1px solid var(--line);
}
.metrics a { display: grid; container-type: inline-size; gap: .26rem; text-decoration: none; padding-inline: clamp(1rem, 2vw, 1.85rem); }
.metrics a:first-child { padding-left: 0; }
.metrics a + a { border-left: 1px solid var(--line); }
.metrics span, .metrics small { color: var(--muted); display: flex; align-items: center; gap: .45rem; font-size: .84rem; }
.metrics a:hover span { color: var(--link); }
.metrics b { font-size: min(clamp(1.65rem, 2.2vw, 2rem), 140cqi / var(--digits, 1)); letter-spacing: -.025em; font-weight: 700; line-height: 1.3; overflow-wrap: anywhere; }
.metrics small, .panel-heading .muted { font-size: .79rem; color: var(--subtle); }
.pending { color: var(--warning); }
.call-count { font-variant-numeric: tabular-nums; transition: color .16s; }
.counting { color: var(--selection-text); }
.spinning { animation: refresh-turn .48s ease-out; }
@keyframes refresh-turn { to { transform: rotate(1turn); } }

.total { color: var(--muted); font-size: .83rem; }
.total strong { color: var(--text); font-size: 1.1rem; margin-inline: .2rem; font-weight: 600; }
ol { margin: 0; padding: 0; list-style: none; }
.ranking a { display: grid; align-items: center; grid-template-columns: 1.35rem minmax(0, 1fr) auto; column-gap: .55rem; row-gap: .22rem; text-decoration: none; font-size: .87rem; }
.ranking li + li { margin-top: .85rem; }
.app { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; font-weight: 500; }
.index { display: grid; place-items: center; height: 1.3rem; font-size: .76rem; background: var(--canvas); color: var(--muted); border-radius: 3px; }
.ranking strong, .ranking small { text-align: right; }
.ranking small { color: var(--subtle); font-size: .76rem; }
.track { grid-column: 2; height: 4px; border-radius: 0; background: var(--selected); }
.track span { display: block; background: var(--data); height: 100%; border-radius: 0; transition: width .26s ease-out; }

.recent-panel { grid-column: 1 / -1; }

@media (max-width: 1080px) {
  .board { grid-template-columns: minmax(0,1fr); }
}
@media (max-width: 1400px) {
  .metrics.wide { grid-template-columns: repeat(2,minmax(0,1fr)); row-gap: 1.25rem; }
  .metrics.wide a:nth-child(3) { border-left: 0; padding-left: 0; }
}
@media (max-width: 750px) {
  .metrics { grid-template-columns: repeat(2,minmax(0,1fr)); row-gap: 1.25rem; }
  .metrics a:nth-child(3) { border-left: 0; padding-left: 0; }
  .metrics.wide a:nth-child(-n+2) { grid-column: 1 / -1; border-left: 0; padding-left: 0; }
  .metrics b { font-size: min(1.45rem, 140cqi / var(--digits, 1)); }
  .metrics span { font-size: .79rem; }
  .day, .refresh { display: none; }
  .urgent-actions { margin-left: 0; }
}
@media (max-width: 420px) {
  .metrics a { padding-inline: .8rem; }
  .metrics a:first-child, .metrics a:nth-child(3) { padding-left: 0; }
  .metrics span .icon { display: none; }
}
</style>
