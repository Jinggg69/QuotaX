<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, ApiError, change, errorMessage } from './api'
import Icon from './Icon.vue'
import CopyValue from './CopyValue.vue'
import LedgerTable from './LedgerTable.vue'
import SubmitButton from './SubmitButton.vue'
import { useSuccessFeedback } from './useSuccessFeedback'
import { setQuotaBalance } from './quotaState'
import { fetchLedger, formatPoints, MAX_GRANT_POINTS, type Balance, type GrantInput, type GrantReceipt, type LedgerEntry } from './quota'

const pendingKey = 'quotax.pendingGrant'
const pending = ref(readPendingGrant())
const points = ref(pending.value?.points ?? '')
const reason = ref(pending.value?.reason ?? '')
const submission = ref<{ receipt: GrantReceipt; points: string }>()
const submitting = ref(false)
const { succeeded, showSuccess } = useSuccessFeedback()
const grantError = ref('')

const balance = ref<Balance>()
const balanceLoading = ref(true)
const balanceError = ref('')

const recent = ref<LedgerEntry[]>([])
const recentLoading = ref(true)
const recentError = ref('')

// 预览本次发放后的可用额度，重试时不对可能已入账的金额重复计算。
const projected = computed(() => {
  const amount = points.value.trim()
  if (pending.value || !balance.value || balanceLoading.value || balanceError.value || !/^[1-9][0-9]{0,18}$/.test(amount)) return
  const total = BigInt(balance.value.available) + BigInt(amount)
  if (total <= MAX_GRANT_POINTS) return formatPoints(total)
})

// 恢复本标签页尚未收到回执的发放，刷新时继续使用原操作号。
function readPendingGrant(): GrantInput | undefined {
  try {
    const stored = sessionStorage.getItem(pendingKey)
    if (!stored) return
    const grant = JSON.parse(stored)
    if (typeof grant?.operationId === 'string' && typeof grant.points === 'string' && typeof grant.reason === 'string') {
      return grant
    }
  } catch {
    // 存储不可用时仍允许在当前页面使用内存中的发放信息。
  }
}

// 保存提交前的完整请求，让刷新和导航后的重试沿用同一操作号。
function savePendingGrant(grant: GrantInput) {
  pending.value = grant
  try {
    sessionStorage.setItem(pendingKey, JSON.stringify(grant))
  } catch {
    // 存储不可用时仍保留本次页面会话中的操作号。
  }
}

// 仅清除已返回明确结果的发放，保留其他页面随后提交的操作。
function clearPendingGrant(operationId: string) {
  pending.value = undefined
  try {
    if (readPendingGrant()?.operationId === operationId) sessionStorage.removeItem(pendingKey)
  } catch {
    // 存储不可用时，页面内的待重试状态已经清除。
  }
}

// 为每次新的发放生成独立的操作号。
function newOperationId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  return 'grant-' + Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')
}

// 重新读取共享账户的当前余额。
async function loadBalance() {
  balanceLoading.value = true
  balanceError.value = ''
  try {
    balance.value = await api<Balance>('/quota')
    setQuotaBalance(balance.value)
  } catch (error) {
    balanceError.value = errorMessage(error)
  } finally {
    balanceLoading.value = false
  }
}

// 从共享账户流水中取最近五条发放记录。
async function loadRecentGrants() {
  recentLoading.value = true
  recentError.value = ''
  try {
    const entries = await fetchLedger()
    recent.value = entries.filter(entry => entry.action === 'GRANT').slice(0, 5)
  } catch (error) {
    recentError.value = errorMessage(error)
  } finally {
    recentLoading.value = false
  }
}

// 发放额度或沿用原操作号重试，收到回执后提示成功并刷新余额和发放记录。
async function submitGrant() {
  if (submitting.value || succeeded.value || balanceLoading.value || recentLoading.value) return
  grantError.value = ''
  submission.value = undefined
  let grant = pending.value
  if (!grant) {
    const amount = points.value.trim()
    const note = reason.value.trim()
    if (!/^[1-9][0-9]{0,18}$/.test(amount) || BigInt(amount) > MAX_GRANT_POINTS) {
      grantError.value = `发放点数须为 1 至 ${formatPoints(MAX_GRANT_POINTS)} 之间的整数。`
      return
    }
    if (!note) {
      grantError.value = '请输入发放原因。'
      return
    }
    grant = { operationId: newOperationId(), points: amount, reason: note }
    savePendingGrant(grant)
  }

  submitting.value = true
  try {
    const receipt = await change<GrantReceipt>('/grants', 'POST', grant)
    submission.value = { receipt, points: grant.points }
    showSuccess()
    clearPendingGrant(grant.operationId)
    points.value = ''
    reason.value = ''
    await Promise.all([loadBalance(), loadRecentGrants()])
  } catch (error) {
    if (error instanceof ApiError && (error.status === 400 || error.status === 409)) {
      clearPendingGrant(grant.operationId)
      grantError.value = error.message
    } else {
      grantError.value = `暂未收到发放回执。请重试同一笔发放（${errorMessage(error)}）。`
    }
  } finally {
    submitting.value = false
  }
}

// 打开页面时加载余额和近期发放记录。
onMounted(() => {
  void loadBalance()
  void loadRecentGrants()
})
</script>

<template>
  <header class="page-title panel-heading">
    <h1>余额与发放</h1>
    <button class="secondary" type="button" :disabled="balanceLoading || submitting" @click="loadBalance">
      <Icon name="refresh" :size="16" />刷新余额
    </button>
  </header>

  <div class="quota-sections grants">
    <section class="panel" aria-labelledby="balance-heading">
      <div class="panel-heading quota-heading">
        <h2 id="balance-heading">共享额度</h2>
        <span class="muted" v-if="balance">余额版本 {{ formatPoints(balance.version) }}</span>
      </div>
      <div aria-live="polite">
        <p v-if="balanceLoading" class="muted">正在读取余额…</p>
        <p v-else-if="balanceError" class="error" role="alert">
          {{ balance ? '余额更新失败，以下为上次读取的余额。' : '余额读取失败。' }}{{ balanceError }}
        </p>
        <dl v-if="balance" class="balance-summary">
          <div class="balance-available">
            <dt>可用额度（点）</dt>
            <dd><strong :style="{ '--digits': balance.available.length }">{{ formatPoints(balance.available) }}</strong></dd>
          </div>
          <div>
            <dt>冻结额度（点）</dt>
            <dd><strong :style="{ '--digits': balance.held.length }">{{ formatPoints(balance.held) }}</strong></dd>
          </div>
        </dl>
      </div>
    </section>

    <section class="panel form-surface" aria-labelledby="grant-heading">
      <h2 id="grant-heading">发放额度</h2>
      <form class="grant-form" @submit.prevent="submitGrant">
        <div class="grant-fields">
          <label>发放点数
            <input v-model="points" placeholder="输入正整数" inputmode="numeric" :readonly="!!pending || submitting" required>
          </label>
          <label>发放原因
            <textarea v-model="reason" maxlength="255" rows="2" placeholder="如本月业务额度补充" :readonly="!!pending || submitting" required></textarea>
          </label>
        </div>
        <p v-if="grantError" class="error" role="alert">{{ grantError }}</p>
        <p v-else-if="pending && !submitting" class="muted">这笔发放尚未收到回执，重试将沿用原操作号。</p>
        <div class="ledger-actions">
          <SubmitButton :pending="submitting && !submission" :success="succeeded"
            :disabled="balanceLoading || recentLoading" pending-label="正在发放" success-label="已发放">
            {{ pending ? '重试发放' : '发放额度' }}
          </SubmitButton>
          <span v-if="projected" class="muted" aria-live="polite">预计可用 <strong>{{ projected }}</strong> 点</span>
        </div>
      </form>
      <div v-if="submission" class="grant-receipt" role="status">
        <strong>发放已入账</strong>
        <span>已发放 {{ formatPoints(submission.points) }} 点</span>
        <span>操作号 <CopyValue :value="submission.receipt.operationId" label="操作号" /></span>
      </div>
    </section>

    <section class="panel section-divider" aria-labelledby="recent-grants-heading">
      <div class="panel-heading quota-heading">
        <h2 id="recent-grants-heading">近期发放记录</h2>
        <RouterLink to="/usage" class="quota-link">查看全部流水</RouterLink>
      </div>
      <div aria-live="polite">
        <p v-if="recentLoading" class="muted">正在加载发放记录…</p>
        <p v-else-if="recentError" class="error" role="alert">发放记录加载失败。{{ recentError }}</p>
        <p v-else-if="!recent.length" class="muted">暂无发放记录。可在上方填写点数和原因，发放额度。</p>
        <LedgerTable v-else :entries="recent" grants-only />
      </div>
    </section>
  </div>
</template>

<style scoped>
.grants { grid-template-columns: minmax(0, .78fr) minmax(0, 1.22fr); }
.grants > :last-child { grid-column: 1 / -1; }
.quota-heading .muted { font-size: .8rem; }
.balance-summary { grid-template-columns: minmax(0,1fr); gap: .9rem; }
.balance-summary div { padding: 0; border: 0; margin: 0; }
.balance-summary div + div { display: flex; gap: .65rem; align-items: baseline; flex-wrap: wrap; border-top: 1px solid var(--line); padding-top: .8rem; }
.balance-summary dd { font-size: 1.12rem; }
.balance-available dd { font-size: clamp(1.8rem, 2.65vw, 2.55rem); letter-spacing: -.03em; }
.ledger-actions span { font-size: .84rem; }
@media (max-width: 1040px) { .grants { grid-template-columns: minmax(0, 1fr); } }
</style>
