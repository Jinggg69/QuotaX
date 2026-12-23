<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { api, ApiError, errorMessage } from './api'
import { callBadgeClass, callStatusLabel, routeLabel, type CallRecord } from './billing'
import {
  demoPresets,
  demoScenarios,
  estimateReservePoints,
  newDemoRequestKey,
  scenarioLabel,
  submitDemoCall,
  type DemoPreset,
  type DemoRoute,
  type DemoScenario,
} from './demo'
import { formatPoints, type Balance } from './quota'
import { setQuotaBalance } from './quotaState'

import CopyValue from './CopyValue.vue'
import Hint from './Hint.vue'
import Icon from './Icon.vue'

interface DemoHistoryItem {
  appId: string
  routeCode: DemoRoute
  scenario: DemoScenario
  text: string
  maxOutputTokens: number | null
  call: CallRecord
}

const apps = ref<{ id: string; name: string }[]>([])
const appsLoading = ref(true)
const appsError = ref('')

const balance = ref<Balance>()
const balanceLoading = ref(true)
const balanceError = ref('')

const appId = ref('')
const routeCode = ref<DemoRoute>('summary')
const scenario = ref<DemoScenario>('SUCCESS')
const requestKey = ref(newDemoRequestKey('summary'))
const text = ref('0123456789')
const maxOutputTokens = ref('10')

const submitting = ref(false)
const callError = ref('')
const demoDisabled = ref(false)
const latest = ref<DemoHistoryItem>()
const history = ref<DemoHistoryItem[]>([])

const appNames = computed(() => new Map(apps.value.map(app => [app.id, app.name])))

const parsedMaxOutput = computed(() => {
  if (routeCode.value !== 'summary') return null
  const raw = maxOutputTokens.value.trim()
  if (!/^[1-9][0-9]*$/.test(raw)) return null
  return Number(raw)
})

const estimatedReserve = computed(() =>
  estimateReservePoints(routeCode.value, text.value, parsedMaxOutput.value),
)

// 将应用 ID 解析为可读应用名，缺失时回退显示原 ID。
function appName(id: string) {
  return appNames.value.get(id) ?? id
}

// 切换路由为按次分类时，自动关闭仅摘要路由支持的超预占场景。
watch(routeCode, next => {
  if (next === 'classify' && scenario.value === 'OVER_CAP') {
    scenario.value = 'SUCCESS'
  }
})

// 加载可选应用列表并默认选中第一个应用。
async function loadApps() {
  appsLoading.value = true
  appsError.value = ''
  try {
    apps.value = await api<{ id: string; name: string }[]>('/apps')
    if (!appId.value && apps.value.length) appId.value = apps.value[0].id
  } catch (failure) {
    appsError.value = errorMessage(failure)
  } finally {
    appsLoading.value = false
  }
}

// 读取共享账户当前余额，用于演示前后实时对照可用与冻结额度变化。
async function loadBalance() {
  balanceLoading.value = true
  balanceError.value = ''
  try {
    balance.value = await api<Balance>('/quota')
    setQuotaBalance(balance.value)
  } catch (failure) {
    balanceError.value = errorMessage(failure)
  } finally {
    balanceLoading.value = false
  }
}

// 套用预置演示脚本并分配新的请求号。
function applyPreset(preset: DemoPreset) {
  routeCode.value = preset.routeCode
  scenario.value = preset.scenario
  text.value = preset.text
  maxOutputTokens.value = preset.maxOutputTokens === null ? '' : String(preset.maxOutputTokens)
  requestKey.value = newDemoRequestKey(preset.routeCode)
  callError.value = ''
}

// 刷新为新的随机请求号，避免意外命中已有幂等记录。
function regenerateKey() {
  requestKey.value = newDemoRequestKey(routeCode.value)
}

// 将某笔历史调用的参数回填到表单，保留原请求号以验证幂等重试或同键异参冲突。
function replayWithSameKey(item: DemoHistoryItem) {
  appId.value = item.appId
  routeCode.value = item.routeCode
  scenario.value = item.scenario
  requestKey.value = item.call.idempotencyKey
  text.value = item.text
  maxOutputTokens.value = item.maxOutputTokens === null ? '' : String(item.maxOutputTokens)
  callError.value = ''
}

// 校验参数并提交演示调用，完成后自动刷新共享余额与本页调用记录。
async function submitCall() {
  if (submitting.value) return
  callError.value = ''
  demoDisabled.value = false

  if (!appId.value) {
    callError.value = '请先选择或创建一个业务应用。'
    return
  }
  const key = requestKey.value.trim()
  const content = text.value.trim()
  if (!key) {
    callError.value = '请输入请求号（幂等键）。'
    return
  }
  if (!content) {
    callError.value = '请输入演示文本内容。'
    return
  }
  if (routeCode.value === 'summary') {
    const limit = parsedMaxOutput.value
    if (limit === null || limit < 1 || limit > 2000) {
      callError.value = '摘要路由的最大输出 Token 须为 1 至 2000 之间的正整数。'
      return
    }
  }

  const maxOut = routeCode.value === 'summary' ? parsedMaxOutput.value : null
  submitting.value = true
  try {
    const result = await submitDemoCall({
      appId: appId.value,
      requestKey: key,
      routeCode: routeCode.value,
      scenario: scenario.value,
      parameters: {
        text: content,
        maxOutputTokens: maxOut,
      },
    })
    const record: DemoHistoryItem = {
      appId: appId.value,
      routeCode: routeCode.value,
      scenario: scenario.value,
      text: content,
      maxOutputTokens: maxOut,
      call: result,
    }
    latest.value = record
    history.value = [record, ...history.value.slice(0, 19)]
    await loadBalance()
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 403 && failure.message.includes('演示模式')) {
      demoDisabled.value = true
    }
    callError.value = errorMessage(failure)
  } finally {
    submitting.value = false
  }
}

// 打开页面时加载应用列表与当前共享余额。
onMounted(() => {
  void loadApps()
  void loadBalance()
})
</script>

<template>
  <header class="page-title panel-heading">
    <div class="heading-inline"><h1>调用演示</h1><span class="badge badge-neutral">本地模拟</span></div>
    <div class="ledger-actions">
      <RouterLink to="/quota" class="quota-link">发放额度</RouterLink>
      <button class="secondary" type="button" :disabled="balanceLoading || submitting" @click="loadBalance">
        <Icon name="refresh" :size="16" />刷新余额
      </button>
    </div>
  </header>

  <div class="balance-strip" aria-live="polite">
    <p v-if="balanceLoading" class="muted">正在读取余额…</p>
    <p v-else-if="balanceError" class="error" role="alert">余额读取失败。{{ balanceError }}</p>
    <template v-else-if="balance">
      <dl class="balance-summary demo-balance">
        <div class="balance-available">
          <dt>可用额度（点）</dt>
          <dd><strong :style="{ '--digits': balance.available.length }">{{ formatPoints(balance.available) }}</strong></dd>
        </div>
        <div>
          <dt>冻结额度（点）</dt>
          <dd><strong :style="{ '--digits': balance.held.length }">{{ formatPoints(balance.held) }}</strong></dd>
        </div>
      </dl>
      <span class="muted version-note">余额版本 {{ formatPoints(balance.version) }}</span>
    </template>
  </div>

  <div class="quota-sections">
    <section class="panel" aria-labelledby="demo-presets-heading">
      <div class="panel-heading">
        <h2 id="demo-presets-heading">快捷场景</h2>
        <span class="muted" style="font-size:.8rem">选择后自动填充下方参数</span>
      </div>
      <div class="preset-grid">
        <button
          v-for="preset in demoPresets"
          :key="preset.id"
          type="button"
          class="secondary preset-btn"
          :title="preset.caseId"
          :aria-pressed="routeCode === preset.routeCode && scenario === preset.scenario"
          :disabled="submitting"
          @click="applyPreset(preset)"
        >
          <strong>{{ preset.title }}</strong>
          <span>{{ preset.hint }}</span>
        </button>
      </div>
    </section>

    <section class="panel" aria-labelledby="demo-form-heading">
      <h2 id="demo-form-heading">发起模拟调用</h2>
      <p v-if="appsError" class="error" role="alert">应用列表加载失败。{{ appsError }}</p>
      <p v-else-if="!appsLoading && !apps.length" class="muted">
        暂无业务应用，请先前往 <RouterLink to="/apps" class="quota-link">应用与 Key</RouterLink> 创建应用。
      </p>

      <form class="demo-form" @submit.prevent="submitCall">
        <div class="demo-grid">
          <div class="ledger-filter-field">
            <label for="demo-app">调用应用</label>
            <select id="demo-app" v-model="appId" :disabled="submitting || !apps.length" required>
              <option v-if="!apps.length" value="">暂无可选应用</option>
              <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
            </select>
          </div>

          <div class="ledger-filter-field">
            <label for="demo-route">接口路由</label>
            <select id="demo-route" v-model="routeCode" :disabled="submitting">
              <option value="summary">summary — 摘要（按 Token 计费）</option>
              <option value="classify">classify — 分类（按次 5 点）</option>
            </select>
          </div>

          <div class="ledger-filter-field">
            <label for="demo-scenario">模拟场景</label>
            <select id="demo-scenario" v-model="scenario" :disabled="submitting">
              <option
                v-for="item in demoScenarios"
                :key="item.value"
                :value="item.value"
                :disabled="item.summaryOnly && routeCode !== 'summary'"
              >
                {{ item.label }}
              </option>
            </select>
          </div>
        </div>

        <div class="demo-key-row">
          <label><span class="label-inline">请求号<Hint text="即 Idempotency-Key，同键重试可验证幂等。" /></span>
            <input v-model="requestKey" maxlength="128" :disabled="submitting" required>
          </label>
          <button class="secondary" type="button" :disabled="submitting" @click="regenerateKey">
            换新请求号
          </button>
        </div>

        <div class="demo-params">
          <label>业务正文
            <textarea v-model="text" rows="2" maxlength="4000" :disabled="submitting" required></textarea>
          </label>
          <label v-if="routeCode === 'summary'">最大输出 Token（1–2000）
            <input v-model="maxOutputTokens" inputmode="numeric" :disabled="submitting" required>
          </label>
        </div>

        <p v-if="demoDisabled" class="error" role="alert">
          后端未开启演示模式（{{ callError }}）。请在启动后端时设置环境变量 <code>QUOTAX_DEMO_ENABLED=true</code> 后重试。
        </p>
        <p v-else-if="callError" class="error" role="alert">{{ callError }}</p>

        <div class="ledger-actions">
          <button :disabled="submitting || !apps.length">
            {{ submitting ? '正在调用…' : '发起演示调用' }}
          </button>
          <span v-if="estimatedReserve !== null" class="muted est-note">
            预计预占 <strong>{{ formatPoints(estimatedReserve) }} 点</strong>
            <Hint :text="routeCode === 'summary' ? '输入字符数 × 1 + 最大输出 Token × 2' : '按次固定单价'" />
          </span>
          <span v-else class="muted est-note">请输入合法文本与输出上限以预览预占点数。</span>
        </div>
      </form>
    </section>

    <section v-if="latest" class="panel" aria-labelledby="demo-result-heading">
      <div class="panel-heading quota-heading">
        <div class="heading-inline">
          <h2 id="demo-result-heading">最近一次调用结果</h2>
          <span :class="callBadgeClass(latest.call.status)">{{ callStatusLabel(latest.call.status) }}</span>
          <span class="badge badge-neutral">{{ routeLabel(latest.routeCode) }}</span>
        </div>
        <button class="secondary" type="button" :disabled="submitting" @click="replayWithSameKey(latest)">
          回填同键重试
        </button>
      </div>

      <dl class="demo-result-grid">
        <div>
          <dt>请求号（requestId）</dt>
          <dd><CopyValue :value="latest.call.requestId" label="请求号" /></dd>
        </div>
        <div>
          <dt>幂等键</dt>
          <dd><CopyValue :value="latest.call.idempotencyKey" label="幂等键" /></dd>
        </div>
        <div>
          <dt>预占 / 实扣（点）</dt>
          <dd class="ledger-points">
            {{ formatPoints(latest.call.reservedPoints) }} /
            <strong>{{ latest.call.chargedPoints === null ? '待定（仍冻结）' : formatPoints(latest.call.chargedPoints) }}</strong>
          </dd>
        </div>
        <div>
          <dt>输入 / 输出 Token</dt>
          <dd class="ledger-points">
            {{ latest.call.inputTokens === null && latest.call.outputTokens === null
              ? '—'
              : `${latest.call.inputTokens ?? 0} / ${latest.call.outputTokens ?? 0}` }}
          </dd>
        </div>
        <div v-if="latest.call.settlementLedgerId">
          <dt>结算/释放流水号</dt>
          <dd><CopyValue :value="latest.call.settlementLedgerId" label="流水号" /></dd>
        </div>
        <div v-if="latest.call.result">
          <dt>模拟业务结果</dt>
          <dd>{{ latest.call.result }}</dd>
        </div>
        <div v-if="latest.call.reason">
          <dt>状态说明</dt>
          <dd>{{ latest.call.reason }}</dd>
        </div>
      </dl>

      <div class="ledger-actions sub-note">
        <RouterLink v-if="latest.call.status === 'PENDING_REVIEW' && latest.scenario === 'OVER_CAP'" to="/reconciliation" class="quota-link">
          前往对账待办扫描并审批按上限结算
        </RouterLink>
        <span v-else-if="latest.call.status === 'PENDING_REVIEW'" class="muted">
          后台恢复任务默认每 30 秒核验回执并自动结算，稍后可在用量与流水查看最新状态。
        </span>
        <RouterLink to="/usage?tab=usage" class="quota-link">查看用量与流水</RouterLink>
        <RouterLink to="/statements" class="quota-link">查看今日账单预览</RouterLink>
      </div>
    </section>

    <section v-if="history.length" class="panel" aria-labelledby="demo-history-heading">
      <h2 id="demo-history-heading">本次会话调用记录</h2>
      <div class="table-wrap ledger-table" tabindex="0" role="region" aria-label="本次会话调用记录">
        <table class="records" aria-label="本次会话调用记录">
          <thead>
            <tr>
              <th scope="col">应用</th>
              <th scope="col">场景</th>
              <th scope="col">幂等键</th>
              <th scope="col">状态</th>
              <th class="num" scope="col">预占 / 实扣（点）</th>
              <th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(item, idx) in history" :key="`${item.call.requestId}-${idx}`">
              <td data-label="应用">{{ appName(item.appId) }}</td>
              <td data-label="场景">{{ scenarioLabel(item.scenario) }}</td>
              <td data-label="幂等键"><CopyValue :value="item.call.idempotencyKey" label="幂等键" compact /></td>
              <td data-label="状态"><span :class="callBadgeClass(item.call.status)">{{ callStatusLabel(item.call.status) }}</span></td>
              <td data-label="预占 / 实扣（点）" class="ledger-points">
                <span>{{ formatPoints(item.call.reservedPoints) }}</span> /
                <strong>{{ item.call.chargedPoints === null ? '—' : formatPoints(item.call.chargedPoints) }}</strong>
              </td>
              <td data-label="操作">
                <button class="quiet" type="button" @click="replayWithSameKey(item)">同键重试</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.balance-strip { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 1rem; padding-bottom: 1.25rem; margin-bottom: var(--gap); border-bottom: 1px solid var(--line); }
.version-note { font-size: .8rem; }
.preset-btn[aria-pressed=true] { border-color: var(--accent); background: var(--selected); }
.est-note { font-size: .84rem; display: inline-flex; align-items: center; }
.est-note strong { color: var(--text); margin-inline: .2rem; }
@media (min-width: 701px) {
  .demo-balance { grid-template-columns: repeat(2, minmax(11rem, auto)); }
}
@media (max-width: 700px) {
  .demo-balance { width: 100%; }
  .demo-balance div { grid-column: 1 / -1; }
}
</style>
