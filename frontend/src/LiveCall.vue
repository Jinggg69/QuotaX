<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useCallEstimate } from './useCallEstimate'
import { callBadgeClass, callStatusLabel, type CallRecord } from './billing'
import { formatPoints } from './quota'
import { errorMessage } from './api'
import CopyValue from './CopyValue.vue'
import Icon from './Icon.vue'
import ModelName from './ModelName.vue'
import Hint from './Hint.vue'

defineProps<{ model: string }>()
const route = ref<'summary' | 'classify'>('summary')
const content = ref('')
const limit = ref<number | ''>(200)
const key = ref('')
const busy = ref(false)
const error = ref('')
const receipt = ref<CallRecord>()
const settled = computed(() => receipt.value?.status === 'SETTLED')
const operation = ref('')

const { parameters, validation, estimate, estimating, estimateError, insufficient, refreshEstimate } =
  useCallEstimate(route, content, limit, operation)
const submitDisabled = computed(() =>
  busy.value || (!operation.value && (!!validation.value || estimating.value || insufficient.value)),
)

// 使用整数计算试算后的可用点数，避免大额余额在浏览器中丢失精度。
const remaining = computed(() => estimate.value
  ? formatPoints(BigInt(estimate.value.availablePoints) - BigInt(estimate.value.reservedPoints))
  : '—')

// 修改参数时清除上一次提交的错误，保留已锁定请求的状态提示。
watch([parameters, key], () => {
  if (!operation.value) error.value = ''
})

// 新建请求时清除旧回执和幂等键，保留输入并重新试算。
function reset() {
  operation.value = ''
  receipt.value = undefined
  error.value = ''
}

// 明确额度不足时解锁重算，结果不明时原键重试，已有请求号时只查状态。
async function submit() {
  if (submitDisabled.value) return
  error.value = ''
  if (!/^qx_[A-Za-z0-9_-]{43}$/.test(key.value)) {
    error.value = '请输入应用与 Key 页面签发的 QuotaX 应用密钥。'
    return
  }
  busy.value = true
  try {
    if (!operation.value) {
      const bytes = crypto.getRandomValues(new Uint8Array(16))
      operation.value = 'live-' + Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')
    }
    const id = receipt.value?.requestId
    const response = await fetch('/v1/calls/' + (id ? encodeURIComponent(id) : route.value), {
      method: id ? 'GET' : 'POST', credentials: 'omit', redirect: 'error', cache: 'no-store',
      headers: {
        Authorization: 'Bearer ' + key.value,
        'Idempotency-Key': operation.value,
        'Content-Type': 'application/json',
      },
      body: id ? undefined : JSON.stringify(parameters.value),
    })
    const data = await response.json().catch(() => undefined)
    if (!data?.requestId) {
      if (!id && response.status === 402 && data?.code === 'INSUFFICIENT_QUOTA') {
        operation.value = ''
        error.value = '提交时 QuotaX 共享额度不足，未冻结点数，也未调用模型。请调整参数或发放额度。'
        return
      }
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
    <div class="heading-inline">
      <h1>AI 调用</h1>
      <span class="badge badge-warning">真实调用</span>
      <Hint :text="'QuotaX 会根据正文自动试算。提交后，正文将发送给 DeepSeek 的 ' + model + ' 模型，可能产生费用。'" />
      <ModelName class="active-model muted" :name="model" provider="deepseek" />
    </div>
  </header>
  <form class="live-workspace" @submit.prevent="submit">
    <div class="demo-form panel form-surface">
      <label>QuotaX 应用 Key
        <input v-model.trim="key" autocomplete="off" type="password" placeholder="qx_ 开头的应用密钥"
          :readonly="busy || !!operation" required>
      </label>
      <div class="demo-params">
        <label>处理方式
          <select v-model="route" :disabled="busy || !!operation">
            <option value="summary">文本摘要（按 Token 计费）</option>
            <option value="classify">文本分类（每次 5 点）</option>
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
      <p v-if="content.trim() && validation" role="alert" class="error">{{ validation }}</p>
    </div>
    <section v-if="!operation" class="panel result" aria-live="polite">
      <div class="panel-heading">
        <h2>费用与预占<Hint text="尚未冻结额度，提交时会重新检查共享余额。输入估算含系统提示，参考费用按当前时段、缓存全未命中和最大输出计算。" /></h2>
        <button type="button" class="quiet" :disabled="!!validation || estimating" @click="refreshEstimate">刷新试算</button>
      </div>
      <p v-if="validation" class="muted">{{ content.trim() ? '修正参数后自动试算。' : '填写正文即可查看预计用量、预占点数和共享余额。' }}</p>
      <p v-else-if="estimating" class="muted">正在试算…</p>
      <p v-else-if="estimateError" class="error">试算失败（{{ estimateError }}）。可刷新试算，或直接提交由服务端核验额度。</p>
      <template v-else-if="estimate">
        <div class="reserve-total">
          <span>预计预占</span>
          <strong>{{ formatPoints(estimate.reservedPoints) }} 点</strong>
        </div>
        <dl>
          <div><dt>共享可用</dt><dd>{{ formatPoints(estimate.availablePoints) }} 点</dd></div>
          <div v-if="insufficient" class="gap"><dt>额度缺口</dt><dd>还差 {{ formatPoints(estimate.shortfallPoints) }} 点</dd></div>
          <div v-else><dt>预占后可用</dt><dd>{{ remaining }} 点</dd></div>
        </dl>
        <div v-if="insufficient" class="ledger-actions remedy warning">
          <button v-if="estimate.affordableMaxOutputTokens" class="secondary" type="button"
            @click="limit = estimate.affordableMaxOutputTokens">将输出上限调至 {{ estimate.affordableMaxOutputTokens }}</button>
          <RouterLink to="/quota" target="_blank" rel="noopener" class="quota-link">去发放额度 ↗</RouterLink>
        </div>
        <dl>
          <div><dt>预计输入 Token</dt><dd>{{ estimate.estimatedInputTokens.toLocaleString('zh-CN') }}</dd></div>
          <div><dt>最大输出 Token</dt><dd>{{ estimate.maxOutputTokens }}</dd></div>
          <div><dt>DeepSeek 参考费用</dt><dd>{{ estimate.estimatedCny === null ? '暂不可用' : '¥' + estimate.estimatedCny }}</dd></div>
        </dl>
      </template>
    </section>
    <div class="submission">
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <div class="ledger-actions">
        <button v-if="!receipt || !['SETTLED', 'RELEASED'].includes(receipt.status)" :disabled="submitDisabled">
          {{ busy ? '请求中…' : receipt ? '查询状态' : operation ? '用原幂等键重试' : '调用 DeepSeek' }}
        </button>
        <button v-if="operation" type="button" class="secondary" :disabled="busy" @click="reset">新建请求</button>
        <RouterLink v-else class="quota-link" to="/apps">签发应用 Key</RouterLink>
      </div>
      <p v-if="operation && !receipt && !busy" class="muted field-hint">
        尚未收到回执。请沿用原幂等键重试，新建请求可能再次扣费。
      </p>
    </div>
    <section v-if="operation" class="panel result" aria-live="polite">
      <div class="panel-heading">
        <h2>结果与扣费</h2>
        <RouterLink class="quota-link" to="/usage?tab=usage">用量与流水</RouterLink>
      </div>
      <div v-if="busy || settled" class="call-feedback">
        <Icon :name="busy ? 'clock' : 'check'" :class="busy ? 'waiting' : 'settled'" :size="20" />
        <div>
          <strong v-if="busy">{{ receipt ? '正在查询调用状态…' : '正在等待模型回执…' }}</strong>
          <strong v-else class="settled">已结算<span v-if="receipt?.chargedPoints != null">，实扣 {{ formatPoints(receipt.chargedPoints) }} 点</span></strong>
          <p class="muted">{{ route === 'summary' ? '文本摘要' : '文本分类' }}　<ModelName :name="model" provider="deepseek" /></p>
        </div>
      </div>
      <template v-if="receipt">
        <p v-if="receipt.reason" class="status">{{ receipt.reason }}</p>
        <p v-if="receipt.status === 'RELEASED'" class="muted field-hint">本次预占已释放，未扣除 QuotaX 点数。</p>
        <p v-if="receipt.result || !receipt.reason" class="answer">{{ receipt.result || '未返回正文' }}</p>
        <dl>
          <div v-if="!settled"><dt>状态</dt><dd><span :class="callBadgeClass(receipt.status)">{{ callStatusLabel(receipt.status) }}</span></dd></div>
          <div><dt>输入 / 输出 Token</dt><dd>{{ receipt.inputTokens ?? '—' }} / {{ receipt.outputTokens ?? '—' }}</dd></div>
          <div><dt>预占点数</dt><dd>{{ formatPoints(receipt.reservedPoints) }}</dd></div>
          <div><dt>实扣点数</dt><dd><strong>{{ receipt.chargedPoints == null ? '—' : formatPoints(receipt.chargedPoints) }}</strong></dd></div>
        </dl>
        <p class="muted field-hint">请求号 <CopyValue :value="receipt.requestId" label="请求号" /></p>
      </template>
      <p v-else-if="!busy" class="muted">暂未确认调用结果，请使用原幂等键重试。</p>
      <p v-if="operation" class="muted field-hint">幂等键 <CopyValue :value="operation" label="幂等键" /></p>
    </section>
  </form>
</template>

<style scoped>
.active-model { font-size: .88rem; overflow-wrap: anywhere; }
.live-workspace { display: grid; grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr); gap: var(--gap); align-items: start; grid-template-rows: auto 1fr; }
.demo-form, .submission { min-width: 0; }
.submission { grid-column: 1; grid-row: 2; }
.result { grid-column: 2; grid-row: 1 / 3; overflow-wrap: anywhere; }
.result .reserve-total { padding: .85rem; background: var(--surface); border-radius: var(--radius); }
.panel-heading h2 { margin: 0; }
.call-feedback { display: flex; align-items: center; gap: .85rem; margin-bottom: 1rem; }
.call-feedback .waiting { color: var(--warning); }
.call-feedback .settled { color: var(--success); }
.call-feedback p { margin-top: .16rem; font-size: .8rem; }
.reserve-total { display: flex; align-items: baseline; justify-content: space-between; flex-wrap: wrap; gap: .5rem; margin-top: 1.2rem; }
.reserve-total strong { font-weight: 600; font-size: 1.55rem; }
.gap dt, .gap dd { color: var(--danger); font-weight: 600; }
.remedy { margin: .8rem 0; gap: 1rem; }
.remedy button { font-size: .88rem; }
.answer { white-space: pre-wrap; line-height: 1.85; padding: 1rem; background: var(--surface); border-radius: var(--radius); max-height: 42vh; overflow: auto; }
dl { margin: .55rem 0; }
dl div { display: flex; flex-wrap: wrap; gap: .4rem; justify-content: space-between; padding: .65rem 0; border-bottom: 1px solid var(--line); }
dt { color: var(--muted); }
dd { margin: 0; font-variant-numeric: tabular-nums; }
@media (max-width: 1060px) {
  .live-workspace { grid-template-columns: minmax(0, 1fr); grid-template-rows: auto; }
  .result, .submission { grid-column: auto; grid-row: auto; }
}
</style>
