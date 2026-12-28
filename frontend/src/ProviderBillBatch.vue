<script setup lang="ts">
import { computed, ref } from 'vue'
import { errorMessage } from './api'
import { yuan } from './analysis'
import { shanghaiYesterday } from './billing'
import { batchDays, billCsvHeader, readBillCsv } from './providerBillCsv'
import { billedTotal, importBillBatch, type BatchReceipt, type BillInput } from './providerBills'
import Icon from './Icon.vue'
import Overlay from './Overlay.vue'
import SubmitButton from './SubmitButton.vue'

const emit = defineEmits<{ close: []; saved: [result: BatchReceipt]; view: [date: string] }>()
const filePicker = ref<HTMLInputElement>()
const fileName = ref('')
const bills = ref<BillInput[]>([])
const receipt = ref<BatchReceipt>()
const reading = ref(false)
const saving = ref(false)
const error = ref('')
const busy = computed(() => reading.value || saving.value)
const lines = computed(() => bills.value.flatMap(bill => bill.lines))
const total = computed(() => billedTotal(lines.value))
const template = 'data:text/csv;charset=utf-8,' + encodeURIComponent('\uFEFF' + billCsvHeader + '\r\n')

// 更换文件先清空旧预览，读入或校验失败时不能误交上一批数据。
async function chooseFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || busy.value || receipt.value) return
  reading.value = true
  bills.value = []
  error.value = ''
  fileName.value = file.name
  try {
    bills.value = await readBillCsv(file)
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    reading.value = false
  }
}

// 运营人员确认后一次提交全部日期，收到成功回执后刷新列表并禁止重复提交。
async function save() {
  if (busy.value || receipt.value || !bills.value.length) return
  saving.value = true
  error.value = ''
  try {
    receipt.value = await importBillBatch(bills.value)
    emit('saved', receipt.value)
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <Overlay v-slot="{ dismiss }" kind="wide" :title="receipt ? '批量核对结果' : '批量导入供应商账单'"
    :locked="busy" @close="emit('close')">
    <template v-if="receipt">
      <div class="panel-heading">
        <h2 role="status">新增 {{ receipt.importedCount }} 天，已有 {{ receipt.unchangedCount }} 天内容相同</h2>
        <strong>{{ yuan(total) }}</strong>
      </div>
      <div class="table-wrap" role="region" aria-label="每日核对结果" tabindex="0">
        <table class="records">
          <thead><tr><th>账单日期</th><th>版本</th><th class="num">供应商费用（元）</th><th>核对状态</th><th class="num">操作</th></tr></thead>
          <tbody>
            <tr v-for="day in receipt.bills" :key="day.date">
              <td data-label="账单日期">{{ day.date }}</td>
              <td data-label="版本">V{{ day.version }}</td>
              <td data-label="供应商费用（元）" class="num">{{ yuan(day.billedCny) }}</td>
              <td data-label="核对状态">
                <span v-if="day.openCount" class="badge badge-danger">{{ day.openCount }} 项待复核</span>
                <span v-else-if="day.confirmedCny !== null" class="badge badge-success">已确认</span>
                <span v-else class="badge badge-neutral">无确认金额</span>
              </td>
              <td data-label="操作" class="num">
                <button class="link-button" :aria-label="'查看 ' + day.date + ' 核对明细'" @click="emit('view', day.date)">
                  查看明细<Icon name="right" :size="14" />
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="muted field-hint">合计包含内容相同的账单。已有账单保留原核对结果，如需更新本地用量，请在明细页重新核对。</p>
      <footer class="ledger-actions"><button @click="dismiss">完成</button></footer>
    </template>
    <form v-else @submit.prevent="save">
      <div class="panel-heading">
        <h2>DeepSeek 人民币账单</h2>
        <a class="quota-link" :href="template" download="deepseek-bills.csv">下载 CSV 模板</a>
      </div>
      <p>按上海日期和请求模型汇总，每个模型每天填一行。日期跨度最多 {{ batchDays }} 天，未填写的日期会跳过。</p>
      <details class="example">
        <summary>填写示例</summary>
        <p class="muted field-hint">依次填写供应商、币种、日期、模型、费用（元）、输入 Token、输出 Token。金额最多保留 12 位小数。</p>
        <code>deepseek,CNY,{{ shanghaiYesterday() }},deepseek-flash,0.000453,129,81</code>
      </details>
      <div class="heading-inline picker">
        <button type="button" class="secondary" :disabled="busy" @click="filePicker?.click()">
          <Icon name="upload" :size="16" />{{ fileName ? '重新选择' : '选择 CSV 文件' }}
        </button>
        <input ref="filePicker" type="file" accept=".csv,text/csv" hidden @change="chooseFile">
        <span class="muted">{{ fileName || 'UTF-8 编码，最大 1 MB' }}</span>
      </div>
      <p v-if="reading" role="status">正在读取账单…</p>
      <template v-if="bills.length">
        <div class="panel-heading">
          <h2 role="status">导入预览 · {{ bills.length }} 天，{{ lines.length }} 条明细</h2>
          <strong>{{ yuan(total) }}</strong>
        </div>
        <section aria-label="每日账单预览">
          <details v-for="(day, index) in bills" :key="day.date" :open="index === 0">
            <summary>
              <span class="date">{{ day.date }}</span><span class="muted">{{ day.lines.length }} 个模型</span>
              <span class="amount">{{ yuan(billedTotal(day.lines)) }}</span>
            </summary>
            <div class="table-wrap" role="region" :aria-label="day.date + ' 模型明细'" tabindex="0">
              <table class="records">
                <thead><tr><th>请求模型</th><th class="num">费用（元）</th><th class="num">输入 Token</th><th class="num">输出 Token</th></tr></thead>
                <tbody>
                  <tr v-for="line in day.lines" :key="line.modelName">
                    <td data-label="请求模型">{{ line.modelName }}</td>
                    <td data-label="费用（元）" class="num">{{ yuan(line.billedCny) }}</td>
                    <td data-label="输入 Token" class="num">{{ line.inputTokens }}</td>
                    <td data-label="输出 Token" class="num">{{ line.outputTokens }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </details>
        </section>
        <p class="muted field-hint">相同账单沿用原记录。任一天与已有账单不一致，整批都不会写入。更正或提交空账单请使用单日操作。</p>
      </template>
      <p v-else-if="!error && !reading" class="muted field-hint">文件只在本地预览，确认后才提交账单明细。</p>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <footer class="ledger-actions">
        <button type="button" class="secondary" :disabled="busy" @click="dismiss">取消</button>
        <SubmitButton :pending="saving" :success="false" :disabled="reading || !bills.length"
          pending-label="核对中…" success-label="核对完成">整批导入并核对</SubmitButton>
      </footer>
    </form>
  </Overlay>
</template>

<style scoped>
.picker { margin: 1rem 0; font-size: .85rem; padding-bottom: 1rem; border-bottom: 1px solid var(--line); }
.picker span { min-width: 0; }
.example { margin-top: .6rem; font-size: .85rem; }
.example summary { color: var(--link); }
code { display: block; margin-top: .45rem; font-size: .8rem; }
summary { cursor: pointer; }
section { border-bottom: 1px solid var(--line); }
section summary { padding: .85rem 0; border-top: 1px solid var(--line); font-size: .875rem; font-variant-numeric: tabular-nums; }
section summary:hover { background: var(--hover); }
.date { font-weight: 500; margin-right: .8rem; }
.amount { float: right; max-width: 47%; text-align: right; }
section summary::after { content: ''; display: block; clear: both; }
strong { color: var(--selection-text); font-weight: 600; font-variant-numeric: tabular-nums; }
footer { justify-content: flex-end; padding-top: 1rem; margin-top: 1.2rem; border-top: 1px solid var(--line); }
@media (max-width: 500px) {
  .amount { float: none; display: block; margin: .2rem 0 0 1rem; max-width: 100%; text-align: left; }
  section .table-wrap { margin-left: 1rem; }
}
</style>
