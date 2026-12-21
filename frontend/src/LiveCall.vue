<script setup lang="ts">
import { ref } from 'vue'
import { callStatusLabel, type CallRecord } from './billing'
import { formatPoints } from './quota'
import { errorMessage } from './api'

defineProps<{ model: string }>()
const route = ref<'summary' | 'classify'>('summary')
const content = ref('')
const limit = ref(200)
const key = ref('')
const busy = ref(false)
const error = ref('')
const receipt = ref<CallRecord>()
const operation = ref('')

// 只有显式新建请求才允许修改已提交的参数并重新计费。
function reset() {
  operation.value = ''
  receipt.value = undefined
  error.value = ''
}

// 首次调用生成幂等键，网络中断后沿用原键，已有请求号时只查询结果。
async function submit() {
  if (busy.value) return
  error.value = ''
  if (!/^qx_[A-Za-z0-9_-]{43}$/.test(key.value)) {
    error.value = '请输入应用与 Key 页面签发的 QuotaX 应用密钥。'
    return
  }
  if (!content.value.trim()) {
    error.value = '请填写需要处理的文本。'
    return
  }
  busy.value = true
  try {
    if (!operation.value) {
      const bytes = crypto.getRandomValues(new Uint8Array(16))
      operation.value = 'live-' + Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')
    }
    const id = receipt.value?.requestId
    const parameters = { text: content.value, maxOutputTokens: route.value === 'summary' ? limit.value : undefined }
    const response = await fetch('/v1/calls/' + (id ? encodeURIComponent(id) : route.value), {
      method: id ? 'GET' : 'POST', credentials: 'omit', redirect: 'error', cache: 'no-store',
      headers: {
        Authorization: 'Bearer ' + key.value,
        'Idempotency-Key': operation.value,
        'Content-Type': 'application/json',
      },
      body: id ? undefined : JSON.stringify(parameters),
    })
    const data = await response.json().catch(() => undefined)
    if (!data?.requestId) {
      if (!id && [400, 401, 403, 404, 422].includes(response.status)) operation.value = ''
      throw new Error(data?.message ?? `请求失败（HTTP ${response.status}），请核对调用记录。`)
    }
    receipt.value = data
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <header class="page-title">
    <h1>AI 调用</h1>
    <p class="field-hint muted">使用 {{ model }} 处理文本。提交后会将正文发送给 DeepSeek，产生模型费用并消耗共享额度。</p>
  </header>
  <div class="live-workspace">
    <form class="demo-form" @submit.prevent="submit">
      <label>QuotaX 应用 Key
        <input v-model.trim="key" autocomplete="off" type="password" placeholder="qx_ 开头的应用密钥"
          :readonly="busy || !!operation" required>
      </label>
      <div class="demo-params">
        <label>处理方式
          <select v-model="route" :disabled="busy || !!operation">
            <option value="summary">文本摘要 · 按 Token 计费</option>
            <option value="classify">文本分类 · 每次 5 点</option>
          </select>
        </label>
        <label v-if="route === 'summary'">最大输出 Token
          <input v-model.number="limit" type="number" min="1" max="2000" required :readonly="busy || !!operation">
        </label>
      </div>
      <label>正文
        <textarea v-model="content" rows="8" :readonly="busy || !!operation" required
          :maxlength="route === 'summary' ? 4000 : 2000" placeholder="输入待处理的文本，请勿包含密钥或敏感信息"></textarea>
      </label>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <div class="ledger-actions">
        <button v-if="!receipt || !['SETTLED', 'RELEASED'].includes(receipt.status)" :disabled="busy">
          {{ busy ? '请求中…' : receipt ? '查询状态' : operation ? '用原请求号重试' : '调用 DeepSeek' }}
        </button>
        <button v-if="operation" type="button" class="secondary" :disabled="busy" @click="reset">新建请求</button>
        <RouterLink v-else class="quota-link" to="/apps">签发应用 Key</RouterLink>
      </div>
      <p v-if="operation && !receipt && !busy" class="muted field-hint">
        尚未收到回执。请沿用原请求号重试，新建请求可能再次扣费。
      </p>
    </form>
    <section class="panel" aria-live="polite">
      <div class="panel-heading">
        <h2>结果与扣费</h2>
        <RouterLink class="quota-link" to="/usage">用量与流水</RouterLink>
      </div>
      <template v-if="receipt">
        <p v-if="receipt.reason" class="status">{{ receipt.reason }}</p>
        <p v-if="receipt.result || !receipt.reason" class="answer">{{ receipt.result || '未返回正文' }}</p>
        <dl>
          <div><dt>状态</dt><dd>{{ callStatusLabel(receipt.status) }}</dd></div>
          <div><dt>输入 / 输出 Token</dt><dd>{{ receipt.inputTokens ?? '—' }} / {{ receipt.outputTokens ?? '—' }}</dd></div>
          <div><dt>预占点数</dt><dd>{{ formatPoints(receipt.reservedPoints) }}</dd></div>
          <div><dt>实扣点数</dt><dd><strong>{{ receipt.chargedPoints == null ? '—' : formatPoints(receipt.chargedPoints) }}</strong></dd></div>
        </dl>
        <p class="muted field-hint">请求号 <code>{{ receipt.requestId }}</code></p>
      </template>
      <p v-else class="muted">{{ busy ? '正在等待模型回执…' : '提交后可在这里核对生成内容、Token 用量和实际扣点。' }}</p>
      <p v-if="operation" class="muted field-hint">幂等键 <code>{{ operation }}</code></p>
    </section>
  </div>
</template>

<style scoped>
.live-workspace { display: grid; grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr); gap: 2.5rem; align-items: start; }
.panel { padding-left: 2.5rem; border-left: 1px solid var(--line); overflow-wrap: anywhere; }
.panel-heading h2 { margin: 0; }
.answer { white-space: pre-wrap; line-height: 1.85; }
dl div { display: flex; justify-content: space-between; padding: .65rem 0; border-bottom: 1px solid var(--line); }
dt { color: var(--muted); }
dd { margin: 0; font-variant-numeric: tabular-nums; }
@media (max-width: 1060px) {
  .live-workspace { grid-template-columns: minmax(0, 1fr); gap: 1.5rem; }
  .panel { padding: 1.5rem 0 0; border-left: 0; border-top: 1px solid var(--line); }
}
</style>
