<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, ApiError, change, errorMessage } from './api'
import LedgerTable from './LedgerTable.vue'
import { fetchLedger, formatPoints, MAX_GRANT_POINTS, type Balance, type GrantInput, type GrantReceipt, type LedgerEntry } from './quota'

const pendingKey = 'quotax.pendingGrant'
const pending = ref(readPendingGrant())
const points = ref(pending.value?.points ?? '')
const reason = ref(pending.value?.reason ?? '')
const submission = ref<{ receipt: GrantReceipt; points: string }>()
const submitting = ref(false)
const grantError = ref('')

const balance = ref<Balance>()
const balanceLoading = ref(true)
const balanceError = ref('')

const recent = ref<LedgerEntry[]>([])
const recentLoading = ref(true)
const recentError = ref('')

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

// 发放额度或沿用原操作号重试，入账后刷新余额和发放记录。
async function submitGrant() {
  if (submitting.value || balanceLoading.value || recentLoading.value) return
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
  <header class="page-title">
    <h1>余额与发放</h1>
  </header>

  <div class="quota-sections">
    <section class="panel" aria-labelledby="balance-heading">
      <div class="panel-heading quota-heading">
        <h2 id="balance-heading">共享额度</h2>
        <button class="secondary" type="button" :disabled="balanceLoading || submitting" @click="loadBalance">
          刷新余额
        </button>
      </div>
      <div aria-live="polite">
        <p v-if="balanceLoading" class="muted">正在读取余额…</p>
        <p v-else-if="balanceError" class="error" role="alert">
          {{ balance ? '余额更新失败，以下为上次读取的余额。' : '余额读取失败。' }}{{ balanceError }}
        </p>
        <dl v-if="balance" class="balance-summary">
          <div class="balance-available">
            <dt>可用额度（点）</dt>
            <dd><strong>{{ formatPoints(balance.available) }}</strong></dd>
          </div>
          <div>
            <dt>冻结额度（点）</dt>
            <dd><strong>{{ formatPoints(balance.held) }}</strong></dd>
          </div>
          <div>
            <dt>余额版本</dt>
            <dd><strong>{{ formatPoints(balance.version) }}</strong></dd>
          </div>
        </dl>
      </div>
    </section>

    <section class="panel" aria-labelledby="grant-heading">
      <h2 id="grant-heading">发放额度</h2>
      <form class="grant-form" @submit.prevent="submitGrant">
        <div class="grant-fields">
          <label>发放点数
            <input v-model="points" inputmode="numeric" :readonly="!!pending || submitting" required>
          </label>
          <label>发放原因
            <textarea v-model="reason" maxlength="255" rows="2" :readonly="!!pending || submitting" required></textarea>
          </label>
        </div>
        <p v-if="grantError" class="error" role="alert">{{ grantError }}</p>
        <p v-else-if="pending && !submitting" class="muted">这笔发放尚未收到回执，重试将沿用原操作号。</p>
        <button :disabled="submitting || balanceLoading || recentLoading">
          {{ submitting ? '正在发放…' : pending ? '重试发放' : '发放额度' }}
        </button>
      </form>
      <div v-if="submission" class="grant-receipt" role="status">
        <strong>发放已入账</strong>
        <span>已发放 {{ formatPoints(submission.points) }} 点</span>
        <span>操作号 <code>{{ submission.receipt.operationId }}</code></span>
      </div>
    </section>

    <section class="panel" aria-labelledby="recent-grants-heading">
      <div class="panel-heading quota-heading">
        <h2 id="recent-grants-heading">近期发放记录</h2>
        <RouterLink to="/usage" class="quota-link">查看全部流水</RouterLink>
      </div>
      <div aria-live="polite">
        <p v-if="recentLoading" class="muted">正在加载发放记录…</p>
        <p v-else-if="recentError" class="error" role="alert">发放记录加载失败。{{ recentError }}</p>
        <p v-else-if="!recent.length" class="muted">暂无发放记录</p>
        <LedgerTable v-else :entries="recent" grants-only />
      </div>
    </section>
  </div>
</template>
