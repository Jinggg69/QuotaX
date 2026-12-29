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
import Hint from './Hint.vue'
import UsageTable from './UsageTable.vue'
import SpendingChart from './SpendingChart.vue'
import Icon from './Icon.vue'

const names = ref(new Map<string, string>())
const account = ref<Balance>()
const report = ref<Overview>()
const failedMessages = ref(0)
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
const hasUrgent = computed(() => openDifferences.value?.length || report.value?.pending || failedMessages.value)

const summary = computed(() => report.value && summarizeSpending(report.value, range.value))
const todayChange = computed(() => {
  const days = summary.value?.days
  if (!days || days.length < 2) return
  const diff = relativeChange(days[days.length - 1].points.toString(), days[days.length - 2].points.toString())
  return diff === '—' ? undefined : diff
})
const wideAmounts = computed(() => [account.value?.available, account.value?.held, summary.value?.today]
  .some(value => String(value ?? '').length > 8))

// 独立读取投递失败数和原有工作台指标，局部加载失败不影响其他模块。
async function load(manual = false) {
  if (manual) refreshId.value++
  loading.value = true
  errors.value = []
  const [quota, overview, apps, messages] = await Promise.allSettled([
    api<Balance>('/quota'), api<Overview>('/overview'), api<{ id: string; name: string }[]>('/apps'),
    api<number>('/messages/failed-count'), refreshOpen(),
  ])
  account.value = quota.status === 'fulfilled' ? quota.value : undefined
  if (account.value) setQuotaBalance(account.value)
  report.value = overview.status === 'fulfilled' ? overview.value : undefined
  failedMessages.value = messages.status === 'fulfilled' ? messages.value : 0
  if (apps.status === 'fulfilled') names.value = new Map(apps.value.map(app => [app.id, app.name]))
  if (quota.status === 'rejected') errors.value.push('无法读取余额。' + errorMessage(quota.reason))
  if (overview.status === 'rejected') errors.value.push('无法读取运营汇总。' + errorMessage(overview.reason))
  if (apps.status === 'rejected') errors.value.push('应用名称暂不可用，已保留应用编号。')
  if (messages.status === 'rejected') errors.value.push('无法读取投递失败数，请刷新工作台。')
  loading.value = false
}

// 登录后读取余额、用量统计、对账待办和投递提醒。
onMounted(load)
</script>

<template>
  <header class="page-title panel-heading">
    <div class="heading-inline">
      <h1>工作台</h1>
      <span class="day" v-if="report"><time :datetime="report.today">{{ report.today }}</time> 上海时间</span>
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
    <div v-if="hasUrgent" class="urgent-banner" :class="{ differences: openDifferences?.length || failedMessages }" role="status">
      <div class="urgent-text">
        <template v-if="openDifferences?.length">
          <strong class="difference-count">{{ openDifferences.length >= 200 ? '200+' : openDifferences.length }} 条对账差异待处理</strong>
          <span v-if="groups.length" class="urgent-detail">（{{ groups.map(g => `${ruleLabel(g.rule)} ${g.count}`).join('，') }}）</span>
        </template>
        <span v-if="report?.pending" class="review-count">
          <strong class="pending">{{ report.pending.toLocaleString('zh-CN') }} 笔</strong>调用待核验
          <Hint text="待核验调用不一定已生成对账差异，可在「用量与流水」单独查看。" />
        </span>
        <strong v-if="failedMessages" class="difference-count">{{ failedMessages.toLocaleString('zh-CN') }} 条预警投递失败</strong>
      </div>
      <div class="urgent-actions">
        <RouterLink v-if="report?.pending" to="/usage?tab=usage&status=PENDING_REVIEW">查看待核验</RouterLink>
        <RouterLink v-if="openDifferences?.length" class="urgent-link" to="/reconciliation?status=OPEN">
          去处理对账
        </RouterLink>
        <RouterLink v-if="failedMessages" class="urgent-link" to="/message-monitor?status=FAILED">查看失败记录</RouterLink>
      </div>
    </div>

    <section class="metrics metric-strip" :class="{ wide: wideAmounts }" aria-label="核心指标">
      <div>
        <RouterLink to="/quota">可用额度（点）</RouterLink>
        <b :style="{ '--digits': account?.available.length }">{{ account ? formatPoints(account.available) : '—' }}</b>
        <small>已冻结 {{ account ? formatPoints(account.held) : '—' }} 点</small>
      </div>
      <div>
        <span class="label-inline">
          <RouterLink to="/statements">今日实扣（点）</RouterLink>
          <Hint label="今日实扣统计口径" text="按结算入账日统计。" />
        </span>
        <b :style="{ '--digits': summary?.today.toString().length }">{{ summary ? formatPoints(summary.today) : '—' }}</b>
        <small>{{ todayChange ? '较昨日 ' + todayChange : '今日结算入账' }}</small>
      </div>
      <div>
        <span class="label-inline">
          <RouterLink :to="{ path: '/usage', query: { tab: 'usage', date: report?.today } }">今日调用（笔）</RouterLink>
          <Hint label="今日调用统计口径" text="按调用发起日统计。" />
        </span>
        <b aria-live="polite">{{ report?.callsToday.toLocaleString('zh-CN') ?? '—' }}</b>
        <small>今日发起调用</small>
      </div>
      <div>
        <RouterLink to="/usage?tab=usage&status=PENDING_REVIEW">待核验（笔）</RouterLink>
        <b :class="{ pending: report?.pending }">{{ report?.pending.toLocaleString('zh-CN') ?? '—' }}</b>
        <small>全部日期</small>
      </div>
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
      <section class="panel ranking-panel">
        <div class="panel-heading"><h2>应用消费排行</h2><span class="muted">近 {{ range }} 天　前 5 名（点）</span></div>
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
        <p v-else class="empty">暂无已结算的应用。<RouterLink class="quota-link" to="/usage?tab=usage">查看调用状态</RouterLink></p>
      </section>
    </template>

    <section v-if="report && !firstRun" class="panel recent-panel section-divider">
      <div class="panel-heading">
        <h2>最近调用</h2>
        <RouterLink class="quota-link" to="/usage?tab=usage">查看全部</RouterLink>
      </div>
      <UsageTable v-if="report.recent.length" :items="report.recent" :names="names" recent />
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

.board { display: grid; grid-template-columns: minmax(0, 1.85fr) minmax(19rem, 1fr); gap: var(--gap) 2.25rem; align-items: start; }

.urgent-banner {
  grid-column: 1 / -1; display: flex; align-items: center; flex-wrap: wrap; gap: .65rem .85rem;
  padding: .75rem 1rem; border-radius: 0 var(--radius) var(--radius) 0;
  background: var(--surface); border-left: 3px solid var(--warning-border);
}
.differences { border-color: var(--danger); }
.difference-count { color: var(--danger); }
.urgent-text { display: flex; align-items: center; flex-wrap: wrap; gap: .25rem; }
.urgent-text strong, .urgent-link { font-weight: 600; }
.urgent-detail { color: var(--muted); font-size: .8125rem; }
.review-count { display: inline-flex; align-items: center; }
.urgent-text > :not(:first-child):not(.urgent-detail) { padding-left: .75rem; border-left: 1px solid var(--line-strong); }
.urgent-actions { margin-left: auto; display: flex; flex-wrap: wrap; gap: .85rem; font-size: .84rem; }

.metrics { grid-column: 1 / -1; display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); }
.metrics > div {
  position: relative; display: grid; container-type: inline-size; gap: .26rem;
  padding-inline: clamp(1rem, 2vw, 1.85rem); font-size: .8125rem;
}
.metrics > div:first-child { padding-left: 0; }
.metrics > div + div { border-left: 1px solid var(--line); }
.metrics a { color: var(--muted); text-decoration: none; }
.metrics a::after { content: ''; position: absolute; inset: 0; }
.metrics .hint { position: relative; }
.metrics a:hover { color: var(--link); text-decoration: underline; }
.metrics b { font-size: min(var(--metric-size), 140cqi / var(--digits, 1)); letter-spacing: -.025em; font-weight: 700; line-height: 1.15; overflow-wrap: anywhere; }
.metrics small, .panel-heading .muted { font-size: .8125rem; color: var(--subtle); }
.pending { color: var(--warning); }
.spinning { animation: refresh-turn .48s ease-out; }
@keyframes refresh-turn { to { transform: rotate(1turn); } }

.total { color: var(--muted); font-size: .83rem; }
.total strong { color: var(--text); font-size: 1.1rem; margin-inline: .2rem; font-weight: 600; }
ol { margin: 0; padding: 0; list-style: none; }
.ranking a { display: grid; align-items: center; grid-template-columns: 1.35rem minmax(0, 1fr) auto; column-gap: .55rem; row-gap: .22rem; text-decoration: none; font-size: .87rem; }
.ranking li + li { margin-top: .9375rem; }
.app { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; font-weight: 500; }
.index { display: grid; place-items: center; height: 1.3rem; font-size: .76rem; color: var(--muted); }
.ranking strong, .ranking small { text-align: right; }
.ranking small { color: var(--subtle); font-size: .76rem; }
.track { grid-column: 2; height: 3px; background: var(--selected); }
.track span { display: block; background: var(--data); height: 100%; border-radius: 0; transition: width .26s ease-out; }

.recent-panel { grid-column: 1 / -1; }
@media (min-width: 1081px) {
  .ranking-panel { border-left: 1px solid var(--line-strong); padding-left: 1.5rem; }
}

@media (max-width: 1080px) {
  .board { grid-template-columns: minmax(0,1fr); row-gap: 1.4rem; }
  .ranking-panel { border-top: 1px solid var(--line-strong); padding-top: 1.25rem; }
}
@media (max-width: 1400px) {
  .metrics.wide { grid-template-columns: repeat(2,minmax(0,1fr)); row-gap: 1.25rem; }
  .metrics.wide > div:nth-child(3) { border-left: 0; padding-left: 0; }
}
@media (max-width: 750px) {
  .metrics { grid-template-columns: repeat(2,minmax(0,1fr)); row-gap: 1.25rem; }
  .metrics > div:nth-child(3) { border-left: 0; padding-left: 0; }
  .metrics.wide > div:nth-child(-n+2) { grid-column: 1 / -1; border-left: 0; padding-left: 0; }
  .urgent-banner { padding: .625rem .75rem; font-size: .8125rem; }
  .urgent-detail { flex-basis: 100%; order: 1; font-size: .75rem; }
  .urgent-text > :not(:first-child):not(.urgent-detail) { padding-left: .4rem; }
  .day, .refresh { display: none; }
  .urgent-actions { margin-left: 0; }
}
@media (max-width: 420px) {
  .metrics > div { padding-inline: .8rem 0; }
  .metrics .label-inline { flex-wrap: wrap; }
}
</style>
