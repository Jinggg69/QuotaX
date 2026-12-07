<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, errorMessage } from './api'
import LedgerTable from './LedgerTable.vue'
import { fetchLedger, type LedgerEntry } from './quota'
import Workspace from './Workspace.vue'

const apps = ref<{ id: string; name: string }[]>([])
const appId = ref('')
const date = ref('')
const appsError = ref('')
const entries = ref<LedgerEntry[]>([])
const loading = ref(true)
const error = ref('')

// 获取应用选项，失败时仍允许按日期查询流水。
async function loadApps() {
  try {
    apps.value = await api<{ id: string; name: string }[]>('/apps')
  } catch (failure) {
    appsError.value = errorMessage(failure)
  }
}

// 使用已填写的应用和日期条件查询额度流水。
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

// 清除筛选条件并重新查询所有额度流水。
function resetFilters() {
  appId.value = ''
  date.value = ''
  return loadLedger()
}

// 打开页面时获取应用选项和未筛选的流水。
onMounted(() => {
  void loadApps()
  void loadLedger()
})
</script>

<template>
  <header class="page-title">
    <h1>用量与流水</h1>
  </header>

  <div class="quota-sections">
    <section class="panel" aria-labelledby="ledger-heading">
      <h2 id="ledger-heading">额度流水</h2>
      <form class="ledger-filters" @submit.prevent="loadLedger">
        <div class="ledger-filter-field">
          <label for="ledger-app">应用</label>
          <select id="ledger-app" v-model="appId" :disabled="loading || !!appsError">
            <option value="">全部记录</option>
            <option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</option>
          </select>
        </div>
        <label>入账日期
          <input v-model="date" type="date" :disabled="loading">
        </label>
        <div class="ledger-actions">
          <button :disabled="loading">查询流水</button>
          <button class="secondary" type="button" :disabled="loading || (!appId && !date)" @click="resetFilters">
            重置条件
          </button>
        </div>
      </form>
      <p v-if="appsError" class="error" role="alert">应用选项加载失败。{{ appsError }}</p>
      <div aria-live="polite">
        <p v-if="loading" class="muted">正在加载额度流水…</p>
        <p v-else-if="error" class="error" role="alert">额度流水加载失败。{{ error }}</p>
        <p v-else-if="entries.length === 0" class="muted">暂无符合条件的流水</p>
        <LedgerTable v-else :entries="entries" />
      </div>
    </section>

    <Workspace title="调用用量" endpoint="/usage" embedded />
  </div>
</template>
