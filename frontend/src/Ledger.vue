<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { api, errorMessage } from './api'
import {
  callStatusOptions,
  fetchUsage,
  type UsageRecord,
} from './billing'
import { useRoute, useRouter } from 'vue-router'
import UsageTable from './UsageTable.vue'
import FilterBar from './FilterBar.vue'
import Hint from './Hint.vue'
import LedgerTable from './LedgerTable.vue'
import { fetchLedger, type LedgerEntry } from './quota'

const route = useRoute()
const router = useRouter()
const activeTab = computed(() => route.query.tab === 'usage' ? 'usage' : 'ledger')

const apps = ref<{ id: string; name: string }[]>([])
const appsError = ref('')

const appId = ref(activeTab.value === 'ledger' ? String(route.query.appId || '') : '')
const date = ref(activeTab.value === 'ledger' ? String(route.query.date || '') : '')
const appliedLedger = ref({ appId: appId.value, date: date.value })
const entries = ref<LedgerEntry[]>([])
const loading = ref(false)
let ledgerStarted = false
const error = ref('')

const usageAppId = ref(activeTab.value === 'usage' ? String(route.query.appId || '') : '')
const usageDate = ref(activeTab.value === 'usage' ? String(route.query.date || '') : '')
const usageStatus = ref(callStatusOptions.find(item => item.value === route.query.status)?.value || '')
const appliedUsage = ref({ appId: usageAppId.value, date: usageDate.value, status: usageStatus.value })
const usageList = ref<UsageRecord[]>([])
const usageLoading = ref(false)
let usageStarted = false
const usageError = ref('')

const appNames = computed(() => new Map(apps.value.map(app => [app.id, app.name])))

// 将应用 ID 解析为可读应用名，缺失时回退显示原 ID。
function appName(id: string) {
  return appNames.value.get(id) ?? id
}

// 获取应用选项，失败时仍允许按日期和状态筛选流水与用量。
async function loadApps() {
  try {
    apps.value = await api<{ id: string; name: string }[]>('/apps')
  } catch (failure) {
    appsError.value = errorMessage(failure)
  }
}

// 将当前页签已提交的条件写入地址，区分调用发起日和流水入账日。
function saveQuery(tab: 'ledger' | 'usage') {
  const filters = tab === 'ledger' ? appliedLedger.value : appliedUsage.value
  const query = Object.fromEntries(Object.entries(filters).filter(([, value]) => value))
  void router.replace({ query: { ...query, tab } })
}

// 左右键在两个页签之间切换，焦点和当前查询视图保持一致。
function switchTab() {
  const next = activeTab.value === 'usage' ? 'ledger' : 'usage'
  document.getElementById('tab-' + next)?.focus()
  saveQuery(next)
}

// 使用已填写的应用和入账日期条件查询额度流水。
async function loadLedger() {
  appliedLedger.value = { appId: appId.value, date: date.value }
  if (ledgerStarted) saveQuery('ledger')
  ledgerStarted = true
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
  appliedUsage.value = { appId: usageAppId.value, date: usageDate.value, status: usageStatus.value }
  if (usageStarted) saveQuery('usage')
  usageStarted = true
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

// 只加载当前可见的列表，避免查询调用时同时拉取所有额度流水。
watch(activeTab, tab => {
  if (tab === 'usage' && !usageStarted) void loadUsage()
  if (tab === 'ledger' && !ledgerStarted) void loadLedger()
}, { immediate: true })

// 加载应用下拉选项和表格名称。
onMounted(loadApps)
</script>

<template>
  <header class="page-title">
    <h1>用量与流水</h1>
  </header>

  <div class="tab-bar" role="tablist" aria-label="用量与流水视图"
    @keydown.left.prevent="switchTab" @keydown.right.prevent="switchTab">
    <button
      id="tab-ledger"
      type="button"
      role="tab"
      class="tab-btn"
      :aria-selected="activeTab === 'ledger'"
      aria-controls="panel-ledger"
      :tabindex="activeTab === 'ledger' ? 0 : -1"
      @click="saveQuery('ledger')"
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
      :tabindex="activeTab === 'usage' ? 0 : -1"
      @click="saveQuery('usage')"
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
    <FilterBar :summary="[appliedLedger.appId ? appName(appliedLedger.appId) : '全部记录', appliedLedger.date].filter(Boolean).join('，')">
      <form class="ledger-filters" @submit.prevent="loadLedger">
        <div class="ledger-filter-field">
          <label for="ledger-app">应用</label>
          <select id="ledger-app" v-model="appId" :disabled="loading || !!appsError">
            <option value="">全部记录</option>
            <option v-if="appId && !appNames.has(appId)" :value="appId">{{ appId }}</option>
            <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
          </select>
        </div>
        <label>入账日期（上海）
          <input v-model="date" type="date" :disabled="loading">
        </label>
        <div class="ledger-actions">
          <button :disabled="loading">查询流水</button>
          <button class="secondary" type="button" :disabled="loading || (!appId && !date)" @click="resetFilters">
            重置条件
          </button>
        </div>
      </form>
    </FilterBar>
    <div aria-live="polite">
      <p v-if="loading" class="muted">正在加载额度流水…</p>
      <p v-else-if="error" class="error" role="alert">额度流水加载失败。{{ error }}</p>
      <p v-else-if="entries.length === 0" class="empty">
        暂无符合条件的流水。
        <button v-if="appliedLedger.appId || appliedLedger.date" class="link-button" @click="resetFilters">重置条件</button>
        <RouterLink v-else class="quota-link" to="/quota">查看余额与发放</RouterLink>
      </p>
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
    <FilterBar :summary="[appliedUsage.appId ? appName(appliedUsage.appId) : '全部应用', appliedUsage.date,
      callStatusOptions.find(item => item.value === appliedUsage.status)?.label].filter(Boolean).join('，')">
      <form class="usage-filters" @submit.prevent="loadUsage">
        <div class="ledger-filter-field">
          <label for="usage-app">应用</label>
          <select id="usage-app" v-model="usageAppId" :disabled="usageLoading || !!appsError">
            <option value="">全部应用</option>
            <option v-if="usageAppId && !appNames.has(usageAppId)" :value="usageAppId">{{ usageAppId }}</option>
            <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
          </select>
        </div>
        <label><span class="label-inline">发起日期（上海）<Hint text="按调用发起日筛选；日账单按结算入账日统计。" /></span>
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
    </FilterBar>
    <div class="panel-heading usage-meta">
      <p v-if="usageList.length >= 200" class="muted field-hint">最多显示最近 200 笔。</p>
      <RouterLink class="quota-link" :to="{ path: '/model-costs', query: { appId: appliedUsage.appId, date: appliedUsage.date } }">查看每日模型成本</RouterLink>
    </div>
    <div aria-live="polite" class="sub-table">
      <p v-if="usageLoading" class="muted">正在加载调用用量…</p>
      <p v-else-if="usageError" class="error" role="alert">调用用量加载失败。{{ usageError }}</p>
      <p v-else-if="usageList.length === 0" class="empty">
        暂无符合条件的调用记录。
        <button v-if="appliedUsage.appId || appliedUsage.date || appliedUsage.status" class="link-button" @click="resetUsageFilters">重置条件</button>
        <RouterLink v-else class="quota-link" to="/demo">前往调用</RouterLink>
      </p>
      <UsageTable v-else :items="usageList" :names="appNames" />
    </div>
  </section>
</template>
