<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, change, errorMessage } from './api'

import CopyValue from './CopyValue.vue'
import Icon from './Icon.vue'
import Overlay from './Overlay.vue'
import SubmitButton from './SubmitButton.vue'
import { useSuccessFeedback } from './useSuccessFeedback'

interface Application { id: string; name: string; createdAt: string }
interface Key { id: string; keyPrefix: string; createdAt: string; revokedAt: string | null }
interface IssuedKey { id: string; secret: string }

const apps = ref<Application[]>([])
const keys = ref<Key[]>([])
const selected = ref<Application>()
const issued = ref<IssuedKey>()
const name = ref('')
const search = ref('')
const creating = ref(false)
const { succeeded, showSuccess } = useSuccessFeedback()
const revoking = ref<Key>()
const matches = computed(() => apps.value.filter(app =>
  app.name.toLowerCase().includes(search.value.trim().toLowerCase())))
const busy = ref(true)
const error = ref('')
const dateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Shanghai' })

// 组装指定应用的 API Key 管理接口路径。
function keyPath(id: string) { return `/apps/${id}/keys` }

// 执行管理操作，并统一处理忙碌状态和错误提示。
async function run(action: () => Promise<void>) {
  busy.value = true
  error.value = ''
  try { await action() }
  catch (e) { error.value = errorMessage(e) }
  finally { busy.value = false }
}

// 切换选中的应用，清除上一应用的 Key 明文并加载列表。
async function show(app: Application) {
  selected.value = app
  issued.value = undefined
  keys.value = []
  keys.value = await api<Key[]>(keyPath(app.id))
}

// 页面加载时获取应用列表，并选中第一个应用。
onMounted(() => run(async () => {
  apps.value = await api<Application[]>('/apps')
  if (apps.value.length) await show(apps.value[0])
}))

// 关闭操作确认框时重置临时状态。
function closeDialog() {
  name.value = ''
  creating.value = false
  revoking.value = undefined
  error.value = ''
}

// 创建成功后立即选中新应用，显示回执后关闭创建框。
function add() {
  if (busy.value || succeeded.value || !name.value.trim()) return
  return run(async () => {
    const app = await change<Application>('/apps', 'POST', { name: name.value.trim() })
    search.value = ''
    showSuccess(() => {
      creating.value = false
      name.value = ''
    })
    apps.value.unshift(app)
    await show(app)
  })
}

// 为指定应用签发 Key，展示明文并刷新列表。
function issue(app: Application) {
  return run(async () => {
    issued.value = await change<IssuedKey>(keyPath(app.id), 'POST')
    keys.value = await api<Key[]>(keyPath(app.id))
  })
}

// 确认后吊销指定 Key，清除相关明文并刷新列表。
function revoke(app: Application, key: Key) {
  if (busy.value || key.revokedAt) return
  return run(async () => {
    await change(`${keyPath(app.id)}/${key.id}`, 'DELETE')
    revoking.value = undefined
    if (issued.value?.id === key.id) issued.value = undefined
    keys.value = await api<Key[]>(keyPath(app.id))
  })
}
</script>

<template>
  <header class="page-title panel-heading">
    <h1>应用与 Key</h1>
    <button class="secondary" :disabled="busy" @click="error = ''; creating = true">
      <Icon name="plus" :size="16" />创建应用
    </button>
  </header>
  <p v-if="error && !creating && !revoking" class="error" role="alert">{{ error }}</p>
  <div class="app-grid">
    <section class="panel" aria-labelledby="apps-heading">
      <div class="panel-heading"><h2 id="apps-heading">应用</h2><span class="muted">{{ apps.length }} 个</span></div>
      <label class="search">
        <Icon name="search" :size="16" />
        <input type="search" v-model="search" aria-label="搜索应用" placeholder="搜索应用名称">
      </label>
      <ul v-if="matches.length" class="app-list">
        <li v-for="app in matches" :key="app.id">
          <button class="app-choice" :aria-pressed="selected?.id === app.id" :disabled="busy" @click="run(() => show(app))">
            {{ app.name }}<Icon v-if="selected?.id === app.id" name="right" :size="16" />
          </button>
        </li>
      </ul>
      <p v-else-if="!busy && !error" class="empty">{{ apps.length ? '没有匹配的应用。' : '暂无应用。' }}</p>
    </section>
    <section class="panel" aria-labelledby="keys-heading">
      <div class="panel-heading">
        <h2 id="keys-heading">{{ selected ? selected.name + '的 Key' : 'API Key' }}</h2>
        <button v-if="selected" :disabled="busy" @click="issue(selected)"><Icon name="plus" :size="16" />签发 Key</button>
      </div>
      <div v-if="selected" class="muted app-id">
        应用编号 <CopyValue :value="selected.id" label="应用编号" />
        <RouterLink class="quota-link" :to="{ path: '/cost-budget', query: { appId: selected.id } }">查看应用预算</RouterLink>
      </div>
      <div v-if="issued" class="issued warning" role="status">
        <strong>请保存此 Key，明文仅在签发时展示。</strong>
        <label>Key 明文<input readonly :value="issued.secret" @focus="($event.target as HTMLInputElement).select()"></label>
        <div class="ledger-actions">
          <CopyValue :value="issued.secret" label="Key 明文" button-only />
          <button class="quiet" @click="issued = undefined">收起明文</button>
        </div>
      </div>
      <div v-if="keys.length" class="table-wrap">
        <table class="records">
          <thead><tr><th>前缀</th><th>签发时间（上海）</th><th>状态</th><th class="num">操作</th></tr></thead>
          <tbody>
            <tr v-for="key in keys" :key="key.id">
              <td data-label="前缀"><code>{{ key.keyPrefix }}</code></td>
              <td data-label="签发时间（上海）">{{ dateFormat.format(new Date(key.createdAt)) }}</td>
              <td data-label="状态">
                <span :class="key.revokedAt ? 'badge badge-neutral' : 'badge badge-success'">{{ key.revokedAt ? '已吊销' : '有效' }}</span>
              </td>
              <td class="num" data-label="操作">
                <button v-if="selected && !key.revokedAt" class="quiet revoke" :disabled="busy"
                  @click="error = ''; revoking = key">吊销</button>
                <span v-else class="muted">—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else-if="busy" class="muted" role="status">正在加载…</p>
      <p v-else-if="!error" class="empty">{{ selected ? '尚未签发 Key。签发后可用于该应用的 API 调用。' : '创建或选择应用后可签发 Key。' }}</p>
    </section>
  </div>
  <Overlay v-if="creating" v-slot="{ dismiss }" kind="confirm" title="创建应用" :locked="busy || succeeded" @close="closeDialog">
    <form class="add-app" @submit.prevent="add">
      <label>应用名称<input v-model="name" :readonly="busy || succeeded" placeholder="如智能客服" required maxlength="100" autofocus></label>
      <p v-if="error && !succeeded" class="error" role="alert">{{ error }}</p>
      <div class="ledger-actions">
        <button type="button" class="secondary" :disabled="busy || succeeded" @click="dismiss">取消</button>
        <SubmitButton :pending="busy" :success="succeeded" :disabled="!name.trim()"
          pending-label="正在创建" success-label="已创建">创建应用</SubmitButton>
      </div>
    </form>
  </Overlay>
  <Overlay v-if="revoking && selected" kind="confirm" title="吊销 API Key" :locked="busy" @close="closeDialog">
    <p>确认吊销「{{ selected.name }}」的 <code>{{ revoking.keyPrefix }}</code>？</p>
    <p class="warning">吊销后，使用该 Key 的新请求将无法通过鉴权。请先确认相关服务已切换密钥。</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <div class="ledger-actions">
      <button class="secondary" :disabled="busy" @click="closeDialog">取消</button>
      <button class="danger-button" :disabled="busy" @click="revoke(selected, revoking)">{{ busy ? '正在吊销…' : '确认吊销' }}</button>
    </div>
  </Overlay>
</template>

<style scoped>
.app-grid { display: grid; grid-template-columns: minmax(14rem, .8fr) minmax(0, 2.2fr); gap: var(--gap); align-items: start; }
.app-grid > :first-child { padding-right: var(--gap); border-right: 1px solid var(--line); }
.app-list { margin: .75rem 0 0; padding: 0; max-height: 58vh; overflow-y: auto; list-style: none; }
.app-choice { display: flex; justify-content: space-between; width: 100%; padding: .72rem; color: var(--text); background: transparent; text-align: left; overflow-wrap: anywhere; }
.app-choice:hover { background: var(--hover); }
.app-choice[aria-pressed=true] { color: var(--accent); background: var(--selected); font-weight: 600; }
.app-id { display: flex; flex-wrap: wrap; gap: .5rem; align-items: center; font-size: .83rem; margin-bottom: 1rem; }
.search { position: relative; }
.search input { padding-left: 2.2rem; }
.search .icon { position: absolute; top: .7rem; left: .7rem; color: var(--subtle); }
.issued { display: grid; gap: .75rem; }
.issued input { font-family: var(--mono); }
.revoke { color: var(--danger); border-color: currentColor; }
.revoke:hover:not(:disabled) { background: var(--danger-soft); border-color: currentColor; }
@container (min-width: 510px) and (max-width: 715px) {
  .records, .records tbody { display: table; width: 100%; }
  .records tbody { display: table-row-group; }
  .records thead { position: static; width: auto; height: auto; clip-path: none; }
  .records tr { display: table-row; }
  .records td { display: table-cell; padding: .7rem; text-align: left; border-bottom: 1px solid var(--line); }
  .records td.num { text-align: right; }
  .records td::before { content: none; }
}
@media (max-width: 800px) {
  .app-grid { grid-template-columns: minmax(0, 1fr); }
  .app-grid > :first-child { padding: 0 0 var(--gap); border: 0; border-bottom: 1px solid var(--line); }
  .app-list { max-height: 10rem; }
}
</style>
