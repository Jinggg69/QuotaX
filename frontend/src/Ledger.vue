<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from './api'
import {
  callStatusLabel,
  callStatusOptions,
  fetchUsage,
  formatShanghaiTime,
  routeLabel,
  type UsageRecord,
} from './billing'
import CostAmount from './CostAmount.vue'
import LedgerTable from './LedgerTable.vue'
import { fetchLedger, formatPoints, type LedgerEntry } from './quota'

const activeTab = ref<'ledger' | 'usage'>('ledger')

const apps = ref<{ id: string; name: string }[]>([])
const appsError = ref('')

const appId = ref('')
const date = ref('')
const entries = ref<LedgerEntry[]>([])
const loading = ref(true)
const error = ref('')

const usageAppId = ref('')
const usageDate = ref('')
const usageStatus = ref('')
const usageList = ref<UsageRecord[]>([])
const usageLoading = ref(true)
const usageError = ref('')

const appNames = computed(() => new Map(apps.value.map(app => [app.id, app.name])))

// 将应用 ID 解析为可读应用名，缺失时回退显示原 ID。
function appName(id: string) {
  return appNames.value.get(id) ?? id
}

// 按调用状态返回对应的徽章样式类名。
function callBadgeClass(status: string) {
  if (status === 'SETTLED') return 'badge badge-success'
  if (status === 'PENDING_REVIEW') return 'badge badge-warning'
  if (status === 'RELEASED') return 'badge badge-danger'
  return 'badge badge-neutral'
}

// 格式化单笔调用的输入与输出 Token 用量，缺失的计量值以占位符展示。
function formatTokens(input: number | null, output: number | null) {
  if (input === null && output === null) return '—'
  return `${input ?? '—'} / ${output ?? '—'}`
}

// 获取应用选项，失败时仍允许按日期和状态筛选流水与用量。
async function loadApps() {
  try {
    apps.value = await api<{ id: string; name: string }[]>('/apps')
  } catch (failure) {
    appsError.value = errorMessage(failure)
  }
}

// 使用已填写的应用和入账日期条件查询额度流水。
async function loadLedger() {
  loading.value = true
  error.value = ''
  try {
    entries.value = await fetchLedger(appId.value, date.value)
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    loading.value = false
  }
}

// 清除流水筛选条件并重新查询所有额度流水。
function resetFilters() {
  appId.value = ''
  date.value = ''
  return loadLedger()
}

// 使用应用、调用发起日和状态条件查询调用用量。
async function loadUsage() {
  usageLoading.value = true
  usageError.value = ''
  try {
    usageList.value = await fetchUsage(usageAppId.value, usageDate.value, usageStatus.value)
  } catch (failure) {
    usageError.value = errorMessage(failure)
  } finally {
    usageLoading.value = false
  }
}

// 清除用量筛选条件并重新查询全部调用用量。
function resetUsageFilters() {
  usageAppId.value = ''
  usageDate.value = ''
  usageStatus.value = ''
  return loadUsage()
}

// 打开页面时加载应用选项、额度流水和调用用量。
onMounted(() => {
  void loadApps()
  void loadLedger()
  void loadUsage()
})
</script>

<template>
  <header class="page-title">
    <h1>用量与流水</h1>
  </header>

  <div class="tab-bar" role="tablist" aria-label="用量与流水视图">
    <button
      id="tab-ledger"
      type="button"
      role="tab"
      class="tab-btn"
      :aria-selected="activeTab === 'ledger'"
      aria-controls="panel-ledger"
      @click="activeTab = 'ledger'"
    >
      额度流水
    </button>
    <button
      id="tab-usage"
      type="button"
      role="tab"
      class="tab-btn"
      :aria-selected="activeTab === 'usage'"
      aria-controls="panel-usage"
      @click="activeTab = 'usage'"
    >
      调用用量
    </button>
  </div>

  <p v-if="appsError" class="error" role="alert">应用选项加载失败。{{ appsError }}</p>

  <section
    v-if="activeTab === 'ledger'"
    id="panel-ledger"
    class="panel"
    role="tabpanel"
    aria-labelledby="tab-ledger"
  >
    <h2>额度流水</h2>
    <form class="ledger-filters" @submit.prevent="loadLedger">
      <div class="ledger-filter-field">
        <label for="ledger-app">应用</label>
        <select id="ledger-app" v-model="appId" :disabled="loading || !!appsError">
          <option value="">全部记录</option>
          <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
        </select>
      </div>
      <label>入账日期（按结算/操作入账日）
        <input v-model="date" type="date" :disabled="loading">
      </label>
      <div class="ledger-actions">
        <button :disabled="loading">查询流水</button>
        <button class="secondary" type="button" :disabled="loading || (!appId && !date)" @click="resetFilters">
          重置条件
        </button>
      </div>
    </form>
    <div aria-live="polite">
      <p v-if="loading" class="muted">正在加载额度流水…</p>
      <p v-else-if="error" class="error" role="alert">额度流水加载失败。{{ error }}</p>
      <p v-else-if="entries.length === 0" class="muted">暂无符合条件的流水</p>
      <LedgerTable v-else :entries="entries" />
    </div>
  </section>

  <section
    v-else
    id="panel-usage"
    class="panel"
    role="tabpanel"
    aria-labelledby="tab-usage"
  >
    <div class="panel-heading"><h2>调用用量</h2><RouterLink to="/model-costs">查看每日模型成本</RouterLink></div>
    <form class="usage-filters" @submit.prevent="loadUsage">
      <div class="ledger-filter-field">
        <label for="usage-app">应用</label>
        <select id="usage-app" v-model="usageAppId" :disabled="usageLoading || !!appsError">
          <option value="">全部应用</option>
          <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
        </select>
      </div>
      <label>日期（按调用发起日）
        <input v-model="usageDate" type="date" :disabled="usageLoading">
      </label>
      <div class="ledger-filter-field">
        <label for="usage-status">状态</label>
        <select id="usage-status" v-model="usageStatus" :disabled="usageLoading">
          <option value="">全部状态</option>
          <option v-for="item in callStatusOptions" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </div>
      <div class="ledger-actions">
        <button :disabled="usageLoading">查询用量</button>
        <button
          class="secondary"
          type="button"
          :disabled="usageLoading || (!usageAppId && !usageDate && !usageStatus)"
          @click="resetUsageFilters"
        >
          重置条件
        </button>
      </div>
    </form>
    <p class="muted field-hint">日期按上海时间的调用发起日筛选，与日账单按结算入账日统计不同。</p>
    <div aria-live="polite" class="sub-table">
      <p v-if="usageLoading" class="muted">正在加载调用用量…</p>
      <p v-else-if="usageError" class="error" role="alert">调用用量加载失败。{{ usageError }}</p>
      <p v-else-if="usageList.length === 0" class="muted">暂无符合条件的调用记录</p>
      <div v-else class="table-wrap ledger-table" tabindex="0" role="region" aria-label="调用用量">
        <table aria-label="调用用量">
          <thead>
            <tr>
              <th scope="col">请求号</th>
              <th scope="col">应用</th>
              <th scope="col">路由与计价</th>
              <th scope="col">发起时间（上海）</th>
              <th scope="col">状态</th>
              <th scope="col">用量（入 / 出 Token）</th>
              <th scope="col">预占 / 实扣（点）</th>
              <th scope="col">缓存命中 / 未命中</th>
              <th scope="col">估算费用（元）</th>
              <th scope="col">流水与说明</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in usageList" :key="item.call.requestId">
              <td class="ledger-reference"><code>{{ item.call.requestId }}</code></td>
              <td>{{ appName(item.appId) }}</td>
              <td>
                {{ routeLabel(item.routeCode) }}
                <div class="muted">{{ item.upstreamModel || item.modelName || '本地模拟' }}</div>
                <div v-if="item.latencyMs != null" class="muted">
                  {{ item.latencyMs }} ms{{ item.finishReason ? ' · ' + item.finishReason : '' }}
                </div>
              </td>
              <td><time :datetime="item.calledAt">{{ formatShanghaiTime(item.calledAt) }}</time></td>
              <td><span :class="callBadgeClass(item.call.status)">{{ callStatusLabel(item.call.status) }}</span></td>
              <td class="ledger-points">{{ formatTokens(item.call.inputTokens, item.call.outputTokens) }}</td>
              <td class="ledger-points">
                <span>{{ formatPoints(item.call.reservedPoints) }}</span> /
                <strong>{{ item.call.chargedPoints === null ? '—' : formatPoints(item.call.chargedPoints) }}</strong>
              </td>
              <td class="ledger-reference">
                {{ item.cost ? formatTokens(item.cost.cacheHit, item.cost.cacheMiss) : '—' }}
              </td>
              <td><CostAmount v-if="item.cost" :cost="item.cost" /><span v-else>—</span></td>
              <td class="ledger-reference">
                <code v-if="item.call.settlementLedgerId">{{ item.call.settlementLedgerId }}</code>
                <span v-if="item.upstreamResponseId" class="muted">上游响应 <code>{{ item.upstreamResponseId }}</code></span>
                <span v-if="item.call.reason" class="muted">{{ item.call.reason }}</span>
                <span v-if="!item.call.settlementLedgerId && !item.call.reason" class="muted">—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </section>
</template>
