<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, change, errorMessage } from './api'

interface Application { id: string; name: string; createdAt: string }
interface Key { id: string; keyPrefix: string; createdAt: string; revokedAt: string | null }
interface IssuedKey { id: string; secret: string }

const apps = ref<Application[]>([])
const keys = ref<Key[]>([])
const selected = ref<Application>()
const issued = ref<IssuedKey>()
const name = ref('')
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

// 创建应用并将其设为当前选中的应用。
function add() {
  return run(async () => {
    const app = await change<Application>('/apps', 'POST', { name: name.value.trim() })
    name.value = ''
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
  if (!window.confirm(`吊销 ${key.keyPrefix}？该 Key 将无法继续使用。`)) return
  return run(async () => {
    await change(`${keyPath(app.id)}/${key.id}`, 'DELETE')
    if (issued.value?.id === key.id) issued.value = undefined
    keys.value = await api<Key[]>(keyPath(app.id))
  })
}
</script>

<template>
  <header class="page-title">
    <h1>应用与 Key</h1>
    <p>为共享账户下的调用应用签发和吊销 API Key。</p>
  </header>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <div class="app-grid">
    <section class="panel" aria-labelledby="apps-heading">
      <h2 id="apps-heading">应用</h2>
      <form class="add-app" @submit.prevent="add">
        <label>应用名称 <input v-model="name" required maxlength="100"></label>
        <button :disabled="busy || !name.trim()">创建应用</button>
      </form>
      <ul v-if="apps.length" class="app-list">
        <li v-for="app in apps" :key="app.id">
          <button class="app-choice" :aria-pressed="selected?.id === app.id" :disabled="busy" @click="run(() => show(app))">{{ app.name }}</button>
        </li>
      </ul>
      <p v-else-if="!busy && !error" class="muted">暂无应用</p>
    </section>
    <section class="panel" aria-labelledby="keys-heading">
      <div class="panel-heading">
        <h2 id="keys-heading">{{ selected ? selected.name + '的 Key' : 'API Key' }}</h2>
        <button v-if="selected" :disabled="busy" @click="issue(selected)">签发 Key</button>
      </div>
      <div v-if="issued" class="issued" role="status">
        <strong>请保存此 Key，仅在签发时展示。</strong>
        <label>Key 明文 <input readonly :value="issued.secret" @focus="($event.target as HTMLInputElement).select()"></label>
        <button class="secondary" @click="issued = undefined">收起明文</button>
      </div>
      <div v-if="keys.length" class="table-wrap">
        <table>
          <thead><tr><th>前缀</th><th>签发时间</th><th>状态</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="key in keys" :key="key.id">
              <td><code>{{ key.keyPrefix }}</code></td>
              <td>{{ dateFormat.format(new Date(key.createdAt)) }}</td>
              <td>{{ key.revokedAt ? '已吊销' : '有效' }}</td>
              <td><button v-if="selected && !key.revokedAt" class="secondary" :disabled="busy" @click="revoke(selected, key)">吊销</button></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else-if="!busy && !error" class="muted">{{ selected ? '暂无 Key' : '创建或选择应用后可签发 Key。' }}</p>
    </section>
  </div>
</template>
