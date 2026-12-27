<script setup lang="ts">
import { ref, toRef, useId } from 'vue'
import { callBadgeClass, callStatusLabel, formatShanghaiTime, routeLabel, shortTime, type UsageRecord } from './billing'
import { yuan } from './analysis'
import { money } from './cost'
import { formatPoints } from './quota'
import { usePages } from './pagination'
import CopyValue from './CopyValue.vue'
import CostAmount from './CostAmount.vue'
import CostBreakdown from './CostBreakdown.vue'
import ModelName from './ModelName.vue'
import Overlay from './Overlay.vue'
import Pager from './Pager.vue'

const props = defineProps<{ items: UsageRecord[]; names: Map<string, string>; recent?: boolean }>()
const { page, size, rows, region, changePage } = usePages(toRef(props, 'items'))
const selected = ref<UsageRecord>()
const costId = useId()
const costOpen = ref(true)

// 只有本地模拟调用显示模拟标识，真实调用优先显示上游回传的模型名。
function model(item: UsageRecord) {
  return item.upstreamModel || item.modelName || (item.providerType === 'deepseek' ? 'DeepSeek' : '本地模拟')
}
</script>

<template>
  <div ref="region" class="table-wrap" tabindex="0" role="region" :aria-label="recent ? '最近调用' : '调用用量'">
    <table class="records usage" :aria-label="recent ? '最近调用' : '调用用量'">
      <thead>
        <tr>
          <th>请求号</th>
          <th>应用 / 模型</th>
          <th>发起时间（上海）</th>
          <th>状态</th>
          <th class="num">实扣点数</th>
          <th class="num">估算费用（元）</th>
          <th class="num">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="item in rows" :key="item.call.requestId" :class="{
          'row-selected': selected === item,
          'wide-number': (item.call.chargedPoints?.length ?? 0) > 9 || (item.cost?.estimatedCny?.split('.')[0]?.length ?? 0) > 6,
        }">
          <td data-label="请求号">
            <CopyValue :value="item.call.requestId" label="请求号" compact />
          </td>
          <td data-label="应用 / 模型">
            <div class="app">
              <strong :title="names.get(item.appId) || item.appId">{{ names.get(item.appId) || item.appId }}</strong>
              <small :title="model(item)"><ModelName :name="model(item)" :provider="item.providerType" /></small>
            </div>
          </td>
          <td data-label="发起时间（上海）">
            <time :datetime="item.calledAt" :title="formatShanghaiTime(item.calledAt)">{{ shortTime(item.calledAt) }}</time>
          </td>
          <td data-label="状态">
            <span :class="callBadgeClass(item.call.status)">{{ callStatusLabel(item.call.status) }}</span>
          </td>
          <td data-label="实扣" class="num charge" :class="{ unknown: item.call.chargedPoints == null }">
            <strong>{{ item.call.chargedPoints == null ? '—' : formatPoints(item.call.chargedPoints) }}</strong>
          </td>
          <td data-label="估算" class="num estimate">
            <span v-if="item.cost?.status === 'SETTLED' && item.cost.estimatedCny === null" class="badge badge-warning">依据不足</span>
            <span v-else :title="yuan(item.cost?.estimatedCny ?? null)">{{ money(item.cost?.estimatedCny ?? null, 4) }}</span>
          </td>
          <td data-label="操作" class="num"><button type="button" class="link-button" @click="selected = item; costOpen = true">详情</button></td>
        </tr>
      </tbody>
    </table>
  </div>
  <Pager :page="page" :total="items.length" :size="size" :capped="items.length >= 200" @change="changePage" />
  <Overlay v-if="selected" title="调用详情" @close="selected = undefined">
    <div class="panel-heading">
      <h2>{{ names.get(selected.appId) || selected.appId }}</h2>
      <span :class="callBadgeClass(selected.call.status)">{{ callStatusLabel(selected.call.status) }}</span>
    </div>
    <p v-if="selected.call.reason" class="warning">{{ selected.call.reason }}</p>
    <dl>
      <div><dt>请求号</dt><dd><CopyValue :value="selected.call.requestId" label="请求号" /></dd></div>
      <div><dt>发起时间（上海）</dt><dd>{{ formatShanghaiTime(selected.calledAt) }}</dd></div>
      <div><dt>路由与计价</dt><dd>{{ routeLabel(selected.routeCode) }}</dd></div>
      <div><dt>请求模型</dt><dd><ModelName :name="selected.modelName || model(selected)" :provider="selected.providerType" /></dd></div>
      <div v-if="selected.upstreamModel"><dt>实际模型</dt><dd><ModelName :name="selected.upstreamModel" :provider="selected.providerType" /></dd></div>
      <div v-if="selected.latencyMs != null"><dt>耗时</dt><dd>{{ selected.latencyMs }} ms</dd></div>
      <div v-if="selected.finishReason"><dt>结束原因</dt><dd>{{ selected.finishReason }}</dd></div>
    </dl>
    <h3>计量与扣费</h3>
    <dl>
      <div><dt>输入 / 输出 Token</dt><dd>{{ selected.call.inputTokens ?? '—' }} / {{ selected.call.outputTokens ?? '—' }}</dd></div>
      <div><dt>缓存命中 / 未命中</dt><dd>{{ selected.cost?.cacheHit ?? '—' }} / {{ selected.cost?.cacheMiss ?? '—' }}</dd></div>
      <div><dt>预占点数</dt><dd>{{ formatPoints(selected.call.reservedPoints) }}</dd></div>
      <div><dt>实扣点数</dt><dd><strong>{{ selected.call.chargedPoints == null ? '—' : formatPoints(selected.call.chargedPoints) }}</strong></dd></div>
      <div>
        <dt>估算费用（元）</dt>
        <dd>
          <CostAmount v-if="selected.cost" v-model:open="costOpen" :cost="selected.cost" :controls="costId" exact />
          <span v-else>—</span>
        </dd>
        <dd v-if="selected.cost && selected.cost.estimatedCny !== null" class="cost-basis">
          <CostBreakdown :id="costId" :cost="selected.cost" :open="costOpen" />
        </dd>
      </div>
    </dl>
    <h3>关联凭证</h3>
    <dl>
      <div><dt>结算 / 释放流水号</dt><dd>
        <CopyValue v-if="selected.call.settlementLedgerId" :value="selected.call.settlementLedgerId" label="流水号" />
        <span v-else>—</span>
      </dd></div>
      <div><dt>上游响应编号</dt><dd>
        <CopyValue v-if="selected.upstreamResponseId" :value="selected.upstreamResponseId" label="上游响应编号" />
        <span v-else>—</span>
      </dd></div>
    </dl>
  </Overlay>
</template>

<style scoped>
.app { max-width: min(16rem, 100%); }
.app > * { display: block; text-overflow: ellipsis; overflow: hidden; white-space: nowrap; }
.app small { color: var(--muted); font-size: .78rem; }
strong { font-weight: 600; }
time { white-space: nowrap; }
h3 { margin: 1.4rem 0 .6rem; padding-top: 1.2rem; border-top: 1px solid var(--line); }
dl > div { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: .3rem 1rem; padding: .48rem 0; }
.cost-basis { flex-basis: 100%; }
dt { color: var(--muted); }
dd { text-align: right; min-width: 0; margin-left: auto; max-width: 100%; }
@container (min-width: 716px) {
  .records { table-layout: fixed; }
  .records :is(th,td):first-child { padding-left: 0; }
  .records :is(th,td):last-child { padding-right: 0; }
  .records :is(th,td) { padding-inline: clamp(.35rem, 1cqw, .85rem); }
  .records th:nth-child(1) { width: 20%; }
  .records th:nth-child(2) { width: 20%; }
  .records th:nth-child(3) { width: 17%; }
  .records th:nth-child(4) { width: 12%; }
  .records th:nth-child(5) { width: 11%; }
  .records th:nth-child(6) { width: 14%; }
}
@container (max-width: 850px) {
  time { font-size: .8rem; }
  .records { font-size: .82rem; }
}
/* 窄屏按调用身份和计费信息分列，详情与编号均保留。 */
@container (max-width: 715px) {
  .usage tr {
    grid-template-columns: minmax(0, 1fr) auto;
    grid-template-areas: "app status" "time charge" "ref cost" ". action";
    align-items: center; gap: .25rem .75rem; padding: .875rem 0;
  }
  .usage .wide-number {
    grid-template-areas: "app status" "time action" "ref ref" "charge charge" "cost cost";
  }
  .usage td { justify-content: start; text-align: left; gap: .25rem; font-size: .8125rem; }
  .usage td::before { display: none; }
  .usage td:first-child { grid-area: ref; color: var(--muted); }
  .usage td:nth-child(2) { grid-area: app; }
  .usage td:nth-child(3) { grid-area: time; color: var(--muted); }
  .usage td:nth-child(4) { grid-area: status; justify-content: end; }
  .usage td.charge { grid-area: charge; }
  .usage td.estimate { grid-area: cost; }
  .usage td.num { justify-content: end; }
  .usage :is(.charge,.estimate)::before { display: inline; margin-right: 0; }
  .usage .charge:not(.unknown)::after { content: '点'; }
  .usage td:last-child { grid-area: action; }
  .usage td .link-button { background: transparent; text-decoration: underline; min-height: 2rem; padding: .25rem; }
  .usage .trace-cell { max-width: 100%; }
}
@container (max-width: 329px) {
  .usage tr { grid-template-areas: "app status" "time action" "ref ref" "charge charge" "cost cost"; }
  .usage :is(.charge,.estimate)::before { margin-right: auto; }
}
</style>
