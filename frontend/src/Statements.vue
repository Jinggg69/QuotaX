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
import Overlay from './Overlay.vue'
import SubmitButton from './SubmitButton.vue'
import { useSuccessFeedback } from './useSuccessFeedback'
import BillTotals from './BillTotals.vue'
import CopyValue from './CopyValue.vue'
import Hint from './Hint.vue'
import Icon from './Icon.vue'
import Pager from './Pager.vue'
import { usePages } from './pagination'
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
const { succeeded, showSuccess } = useSuccessFeedback()
const generatingBill = computed(() => generating.value || succeeded.value)
const generateError = ref('')
const generateNotice = ref('')

const selectedBill = ref<Bill>()
const lines = ref<BillLine[]>([])
const linesLoading = ref(false)
const linesError = ref('')
let request = 0
const { page, size, rows, region, changePage } = usePages(statements)
const { page: linePage, size: lineSize, rows: lineRows, region: lineRegion, changePage: changeLinePage } = usePages(lines)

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
}

// 关闭抽屉并忽略尚未返回的明细，避免覆盖下一张账单。
function closeBill() {
  request++
  selectedBill.value = undefined
  linesLoading.value = false
}

// 选中某日账单或今日预览，只接收当前抽屉的最新明细。
async function selectBill(bill: Bill) {
  const id = ++request
  selectedBill.value = bill
  linesLoading.value = true
  linesError.value = ''
  try {
    const result = await fetchStatementLines(bill.bookDay)
    if (id === request) lines.value = result
  } catch (failure) {
    if (id !== request) return
    lines.value = []
    linesError.value = errorMessage(failure)
  } finally {
    if (id === request) linesLoading.value = false
  }
}

// 出账后立即刷新列表，成功提示结束后展开本次账单明细。
async function submitGenerate() {
  const day = generateDate.value.trim()
  if (!day || generatingBill.value || statementsLoading.value) return
  generating.value = true
  generateError.value = ''
  generateNotice.value = ''
  try {
    const bill = await generateStatement(day)
    generateNotice.value = `已完成 ${bill.bookDay} 出账（${statementStatusLabel(bill.status)}），总实扣 ${formatPoints(bill.chargedPoints)} 点。`
    showSuccess(() => void selectBill(bill))
    void loadStatements()
  } catch (failure) {
    generateError.value = errorMessage(failure)
  } finally {
    generating.value = false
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
  <header class="page-title panel-heading">
    <h1>日账单</h1>
    <button class="secondary" type="button" :disabled="previewLoading || statementsLoading || generatingBill" @click="refreshAll">
      <Icon name="refresh" :size="16" />刷新账单
    </button>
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
            :disabled="linesLoading || generatingBill || previewLoading || !!previewError"
            @click="selectBill(preview)"
          >
            查看今日明细
          </button>
        </div>
      </div>

      <div aria-live="polite">
        <p v-if="previewLoading" class="muted">正在汇总今日已结算扣费…</p>
        <p v-else-if="previewError" class="error" role="alert">今日预览加载失败。{{ previewError }}</p>
        <template v-else-if="preview">
          <dl class="balance-summary metric-strip">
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

          <BillTotals v-if="preview.applications.length" :items="preview.applications" :names="appNames" />
          <p v-else class="muted sub-note">今日暂无已结算扣费。</p>
        </template>
      </div>
    </section>

    <section class="panel form-surface" aria-labelledby="generate-heading">
      <h2 id="generate-heading">手动出账</h2>
      <form class="generate-form" @submit.prevent="submitGenerate">
        <label>入账日（上海，仅支持已结束日期）
          <input v-model="generateDate" type="date" :max="shanghaiYesterday()" :disabled="generatingBill" required>
        </label>
        <div class="ledger-actions">
          <SubmitButton :pending="generating" :success="succeeded" :disabled="statementsLoading || !generateDate"
            pending-label="正在出账" success-label="出账完成">生成日账单</SubmitButton>
          <Hint text="同一自然日重复出账会保留已有账单快照，不会覆盖草稿或已发布账单。" />
        </div>
      </form>
      <p v-if="generateError" class="error sub-note" role="alert">{{ generateError }}</p>
      <div v-if="generateNotice" class="grant-receipt" role="status">
        <strong>出账完成</strong>
        <span>{{ generateNotice }}</span>
      </div>
    </section>

    <section class="panel section-divider" aria-labelledby="statements-heading">
      <h2 id="statements-heading">历史日账单</h2>
      <div aria-live="polite">
        <p v-if="statementsLoading" class="muted">正在加载日账单列表…</p>
        <p v-else-if="statementsError" class="error" role="alert">日账单列表加载失败。{{ statementsError }}</p>
        <p v-else-if="!statements.length" class="muted">暂无已生成的日账单。可在上方为已结束的自然日手动出账。</p>
        <div v-else ref="region" class="table-wrap ledger-table" tabindex="0" role="region" aria-label="历史日账单">
          <table class="records" aria-label="历史日账单">
            <thead>
              <tr>
                <th scope="col">入账日（上海）</th>
                <th scope="col">状态</th>
                <th class="num" scope="col">消费应用数</th>
                <th class="num" scope="col">结算笔数</th>
                <th class="num" scope="col">总实扣点数</th>
                <th class="num" scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="bill in rows"
                :key="bill.bookDay"
                :class="{ 'row-selected': selectedBill?.bookDay === bill.bookDay && selectedBill?.status !== 'PREVIEW' }"
              >
                <td data-label="入账日（上海）"><strong>{{ bill.bookDay }}</strong></td>
                <td data-label="状态"><span :class="statusBadgeClass(bill.status)">{{ statementStatusLabel(bill.status) }}</span></td>
                <td class="num" data-label="消费应用数">{{ bill.applications.length }}</td>
                <td class="num" data-label="结算笔数">{{ sumBillCalls(bill) }}</td>
                <td class="num" data-label="总实扣点数"><strong>{{ formatPoints(bill.chargedPoints) }}</strong></td>
                <td class="num" data-label="操作">
                  <button class="link-button" :disabled="generatingBill" type="button" @click="selectBill(bill)">查看明细</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <Pager v-if="!statementsLoading && !statementsError" :total="statements.length" :size="size" :page="page"
          :capped="statements.length >= 90" @change="changePage" />
      </div>
    </section>
  </div>
  <Overlay v-if="selectedBill" kind="wide" :title="'账单明细　' + selectedBill.bookDay" @close="closeBill">
    <div class="heading-inline">
      <span :class="statusBadgeClass(selectedBill.status)">{{ statementStatusLabel(selectedBill.status) }}</span>
      <span>合计 <strong>{{ formatPoints(selectedBill.chargedPoints) }}</strong> 点</span>
      <span class="muted">{{ sumBillCalls(selectedBill) }} 笔结算</span>
    </div>
    <BillTotals v-if="selectedBill.applications.length" :items="selectedBill.applications" :names="appNames" />
    <div aria-live="polite" class="sub-table">
      <h3>结算明细</h3>
      <p v-if="linesLoading" class="muted">正在加载账单明细…</p>
      <p v-else-if="linesError" class="error" role="alert">账单明细加载失败。{{ linesError }}
        <button class="quiet" @click="selectBill(selectedBill)">重试</button>
      </p>
      <p v-else-if="!lines.length" class="empty">该入账日无已结算扣费明细。</p>
      <template v-else>
        <div ref="lineRegion" class="table-wrap sub-table" role="region" aria-label="账单明细" tabindex="0">
          <table class="records" aria-label="账单明细">
            <thead><tr>
              <th>应用 / 原调用时间（上海）</th>
              <th>关联凭证</th>
              <th class="num">实扣点数</th>
            </tr></thead>
            <tbody>
              <tr v-for="line in lineRows" :key="line.callLedgerId">
                <td data-label="应用 / 原调用时间（上海）">
                  <div>{{ appName(line.appId) }}<p class="muted">{{ formatShanghaiTime(line.calledAt) }}</p></div>
                </td>
                <td data-label="关联凭证">
                  <div class="references">
                    <span>请求号</span><CopyValue :value="line.requestId" label="请求号" compact />
                    <span>流水号</span><CopyValue :value="line.callLedgerId" label="结算流水号" compact />
                    <span>回执编号</span>
                    <CopyValue v-if="line.providerReceiptId" :value="line.providerReceiptId" label="回执编号" compact />
                    <span v-else class="muted">无回执</span>
                  </div>
                </td>
                <td class="num" data-label="实扣点数"><strong>{{ formatPoints(line.chargedPoints) }}</strong></td>
              </tr>
            </tbody>
          </table>
        </div>
        <Pager :total="lines.length" :page="linePage" :size="lineSize" @change="changeLinePage" />
      </template>
    </div>
  </Overlay>
</template>

<style scoped>
.references { display: grid; grid-template-columns: auto minmax(0, 1fr); align-items: center; gap: .2rem .8rem; text-align: left; }
.references > span:nth-child(odd) { color: var(--muted); font-size: .8rem; }
.sub-table h3 { margin-block: 1.6rem .6rem; }
</style>
