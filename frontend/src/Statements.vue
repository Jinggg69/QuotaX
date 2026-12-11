<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from './api'
import {
  fetchPreview,
  fetchStatementLines,
  fetchStatements,
  formatShanghaiTime,
  generateStatement,
  shanghaiYesterday,
  statementStatusLabel,
  sumBillCalls,
  type Bill,
  type BillLine,
} from './billing'
import { formatPoints } from './quota'

const apps = ref<{ id: string; name: string }[]>([])
const preview = ref<Bill>()
const previewLoading = ref(true)
const previewError = ref('')

const statements = ref<Bill[]>([])
const statementsLoading = ref(true)
const statementsError = ref('')

const generateDate = ref(shanghaiYesterday())
const generating = ref(false)
const generateError = ref('')
const generateNotice = ref('')

const selectedBill = ref<Bill>()
const lines = ref<BillLine[]>([])
const linesLoading = ref(false)
const linesError = ref('')
const copiedKey = ref('')
let copiedTimer: ReturnType<typeof setTimeout> | undefined

const appNames = computed(() => new Map(apps.value.map(app => [app.id, app.name])))

// 将应用 ID 解析为可读应用名，缺失时回退显示原 ID。
function appName(appId: string) {
  return appNames.value.get(appId) ?? appId
}

// 按账单状态返回对应的徽章样式类名。
function statusBadgeClass(status: string) {
  if (status === 'PUBLISHED') return 'badge badge-success'
  if (status === 'DRAFT') return 'badge badge-warning'
  return 'badge badge-neutral'
}

// 读取应用列表以展示账单中的业务应用名称。
async function loadApps() {
  try {
    apps.value = await api<{ id: string; name: string }[]>('/apps')
  } catch {
    // 应用名加载失败时继续展示应用编号，不影响账单核对。
  }
}

// 加载今天（上海时间）的实时账单预览。
async function loadPreview() {
  previewLoading.value = true
  previewError.value = ''
  try {
    preview.value = await fetchPreview()
  } catch (failure) {
    previewError.value = errorMessage(failure)
  } finally {
    previewLoading.value = false
  }
}

// 加载已生成的日账单列表。
async function loadStatements() {
  statementsLoading.value = true
  statementsError.value = ''
  try {
    statements.value = await fetchStatements()
  } catch (failure) {
    statementsError.value = errorMessage(failure)
  } finally {
    statementsLoading.value = false
  }
}

// 刷新页面中的今日预览与历史日账单列表。
async function refreshAll() {
  await Promise.all([loadPreview(), loadStatements()])
  if (selectedBill.value) {
    const refreshed = selectedBill.value.status === 'PREVIEW'
      ? preview.value
      : statements.value.find(item => item.bookDay === selectedBill.value?.bookDay)
    if (refreshed) await selectBill(refreshed)
  }
}

// 选中某日账单或今日预览，并加载对应入账日的明细列表。
async function selectBill(bill: Bill) {
  selectedBill.value = bill
  linesLoading.value = true
  linesError.value = ''
  try {
    lines.value = await fetchStatementLines(bill.bookDay)
  } catch (failure) {
    lines.value = []
    linesError.value = errorMessage(failure)
  } finally {
    linesLoading.value = false
  }
}

// 提交手动出账请求，为指定已结束自然日生成或复用日账单并展开明细。
async function submitGenerate() {
  const day = generateDate.value.trim()
  if (!day || generating.value) return
  generating.value = true
  generateError.value = ''
  generateNotice.value = ''
  try {
    const bill = await generateStatement(day)
    generateNotice.value = `已完成 ${bill.bookDay} 出账（${statementStatusLabel(bill.status)}），总实扣 ${formatPoints(bill.chargedPoints)} 点。`
    await loadStatements()
    await selectBill(bill)
  } catch (failure) {
    generateError.value = errorMessage(failure)
  } finally {
    generating.value = false
  }
}

// 复制明细中的请求号、流水号或回执编号，便于运营追溯核对。
async function copyId(key: string, value: string) {
  try {
    await navigator.clipboard.writeText(value)
    copiedKey.value = key
    if (copiedTimer) clearTimeout(copiedTimer)
    copiedTimer = setTimeout(() => { copiedKey.value = '' }, 1600)
  } catch {
    // 剪贴板不可用时静默忽略，用户仍可直接选中文本复制。
  }
}

// 打开页面时加载应用列表、今日预览与历史日账单。
onMounted(() => {
  void loadApps()
  void loadPreview()
  void loadStatements()
})
</script>

<template>
  <header class="page-title">
    <h1>日账单</h1>
  </header>

  <div class="quota-sections">
    <section class="panel" aria-labelledby="preview-heading">
      <div class="panel-heading quota-heading">
        <div class="heading-inline">
          <h2 id="preview-heading">今日预览</h2>
          <span v-if="preview" class="badge badge-neutral">{{ preview.bookDay }}（上海入账日）</span>
        </div>
        <div class="ledger-actions">
          <button
            v-if="preview"
            class="secondary"
            type="button"
            :disabled="linesLoading"
            @click="selectBill(preview)"
          >
            查看今日明细
          </button>
          <button class="secondary" type="button" :disabled="previewLoading || statementsLoading" @click="refreshAll">
            刷新账单
          </button>
        </div>
      </div>

      <div aria-live="polite">
        <p v-if="previewLoading" class="muted">正在汇总今日已结算扣费…</p>
        <p v-else-if="previewError" class="error" role="alert">今日预览加载失败。{{ previewError }}</p>
        <template v-else-if="preview">
          <dl class="balance-summary">
            <div class="balance-available">
              <dt>今日净扣费（点）</dt>
              <dd><strong>{{ formatPoints(preview.chargedPoints) }}</strong></dd>
            </div>
            <div>
              <dt>今日结算笔数</dt>
              <dd><strong>{{ sumBillCalls(preview) }}</strong></dd>
            </div>
            <div>
              <dt>消费应用数</dt>
              <dd><strong>{{ preview.applications.length }}</strong></dd>
            </div>
          </dl>

          <div v-if="preview.applications.length" class="table-wrap sub-table" tabindex="0" role="region" aria-label="今日按应用汇总">
            <table aria-label="今日按应用汇总">
              <thead>
                <tr>
                  <th scope="col">应用</th>
                  <th scope="col">结算笔数</th>
                  <th scope="col">输入 Token</th>
                  <th scope="col">输出 Token</th>
                  <th scope="col">实扣点数</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in preview.applications" :key="item.appId">
                  <td>{{ appName(item.appId) }}</td>
                  <td class="ledger-points">{{ item.count }}</td>
                  <td class="ledger-points">{{ item.inputTokens }}</td>
                  <td class="ledger-points">{{ item.outputTokens }}</td>
                  <td class="ledger-points"><strong>{{ formatPoints(item.chargedPoints) }}</strong></td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="muted sub-note">今日暂无已结算扣费。</p>
        </template>
      </div>
    </section>

    <section class="panel" aria-labelledby="generate-heading">
      <h2 id="generate-heading">手动出账</h2>
      <form class="generate-form" @submit.prevent="submitGenerate">
        <label>入账日（上海，仅支持已结束日期）
          <input v-model="generateDate" type="date" :disabled="generating" required>
        </label>
        <button :disabled="generating || !generateDate">
          {{ generating ? '正在出账…' : '生成日账单' }}
        </button>
      </form>
      <p class="muted field-hint">同一自然日重复出账会保留已有账单快照，不会覆盖草稿或已发布账单。</p>
      <p v-if="generateError" class="error sub-note" role="alert">{{ generateError }}</p>
      <div v-if="generateNotice" class="grant-receipt" role="status">
        <strong>出账完成</strong>
        <span>{{ generateNotice }}</span>
      </div>
    </section>

    <section class="panel" aria-labelledby="statements-heading">
      <h2 id="statements-heading">历史日账单</h2>
      <div aria-live="polite">
        <p v-if="statementsLoading" class="muted">正在加载日账单列表…</p>
        <p v-else-if="statementsError" class="error" role="alert">日账单列表加载失败。{{ statementsError }}</p>
        <p v-else-if="!statements.length" class="muted">暂无已生成的日账单。可在上方为已结束的自然日手动出账。</p>
        <div v-else class="table-wrap ledger-table" tabindex="0" role="region" aria-label="历史日账单">
          <table aria-label="历史日账单">
            <thead>
              <tr>
                <th scope="col">入账日（上海）</th>
                <th scope="col">状态</th>
                <th scope="col">消费应用数</th>
                <th scope="col">结算笔数</th>
                <th scope="col">总实扣点数</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="bill in statements"
                :key="bill.bookDay"
                :class="{ 'row-selected': selectedBill?.bookDay === bill.bookDay && selectedBill?.status !== 'PREVIEW' }"
              >
                <td class="ledger-points"><strong>{{ bill.bookDay }}</strong></td>
                <td><span :class="statusBadgeClass(bill.status)">{{ statementStatusLabel(bill.status) }}</span></td>
                <td class="ledger-points">{{ bill.applications.length }}</td>
                <td class="ledger-points">{{ sumBillCalls(bill) }}</td>
                <td class="ledger-points"><strong>{{ formatPoints(bill.chargedPoints) }}</strong></td>
                <td>
                  <button class="quiet" type="button" @click="selectBill(bill)">查看明细</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </section>

    <section v-if="selectedBill" class="panel" aria-labelledby="lines-heading">
      <div class="panel-heading quota-heading">
        <div class="heading-inline">
          <h2 id="lines-heading">账单明细：{{ selectedBill.bookDay }}</h2>
          <span :class="statusBadgeClass(selectedBill.status)">{{ statementStatusLabel(selectedBill.status) }}</span>
          <span class="muted">合计 {{ formatPoints(selectedBill.chargedPoints) }} 点</span>
        </div>
        <button class="quiet" type="button" @click="selectedBill = undefined">收起明细</button>
      </div>

      <div v-if="selectedBill.applications.length && selectedBill.status !== 'PREVIEW'" class="table-wrap sub-table" tabindex="0" role="region" aria-label="按应用汇总">
        <table aria-label="按应用汇总">
          <thead>
            <tr>
              <th scope="col">应用</th>
              <th scope="col">结算笔数</th>
              <th scope="col">输入 Token</th>
              <th scope="col">输出 Token</th>
              <th scope="col">实扣点数</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in selectedBill.applications" :key="item.appId">
              <td>{{ appName(item.appId) }}</td>
              <td class="ledger-points">{{ item.count }}</td>
              <td class="ledger-points">{{ item.inputTokens }}</td>
              <td class="ledger-points">{{ item.outputTokens }}</td>
              <td class="ledger-points"><strong>{{ formatPoints(item.chargedPoints) }}</strong></td>
            </tr>
          </tbody>
        </table>
      </div>

      <div aria-live="polite" class="sub-table">
        <p v-if="linesLoading" class="muted">正在加载账单明细…</p>
        <p v-else-if="linesError" class="error" role="alert">账单明细加载失败。{{ linesError }}</p>
        <p v-else-if="!lines.length" class="muted">该入账日无已结算扣费明细。</p>
        <div v-else class="table-wrap ledger-table" tabindex="0" role="region" aria-label="账单明细">
          <table aria-label="账单明细">
            <thead>
              <tr>
                <th scope="col">应用</th>
                <th scope="col">请求号</th>
                <th scope="col">结算流水号</th>
                <th scope="col">回执编号</th>
                <th scope="col">原调用时间（上海）</th>
                <th scope="col">实扣点数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="line in lines" :key="line.callLedgerId">
                <td>{{ appName(line.appId) }}</td>
                <td>
                  <span class="trace-cell">
                    <code>{{ line.requestId }}</code>
                    <button
                      class="copy-btn"
                      type="button"
                      @click="copyId(`req-${line.callLedgerId}`, line.requestId)"
                    >
                      {{ copiedKey === `req-${line.callLedgerId}` ? '已复制' : '复制' }}
                    </button>
                  </span>
                </td>
                <td>
                  <span class="trace-cell">
                    <code>{{ line.callLedgerId }}</code>
                    <button
                      class="copy-btn"
                      type="button"
                      @click="copyId(`led-${line.callLedgerId}`, line.callLedgerId)"
                    >
                      {{ copiedKey === `led-${line.callLedgerId}` ? '已复制' : '复制' }}
                    </button>
                  </span>
                </td>
                <td>
                  <span v-if="line.providerReceiptId" class="trace-cell">
                    <code>{{ line.providerReceiptId }}</code>
                    <button
                      class="copy-btn"
                      type="button"
                      @click="copyId(`rec-${line.callLedgerId}`, line.providerReceiptId)"
                    >
                      {{ copiedKey === `rec-${line.callLedgerId}` ? '已复制' : '复制' }}
                    </button>
                  </span>
                  <span v-else class="muted">无回执</span>
                </td>
                <td><time :datetime="line.calledAt">{{ formatShanghaiTime(line.calledAt) }}</time></td>
                <td class="ledger-points"><strong>{{ formatPoints(line.chargedPoints) }}</strong></td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </section>
  </div>
</template>
