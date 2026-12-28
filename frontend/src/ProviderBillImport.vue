<script setup lang="ts">
import { computed, ref } from 'vue'
import { ApiError, errorMessage } from './api'
import { shanghaiYesterday } from './billing'
import { importBill, importedLines, validateBill, type ImportLine, type ProviderBill } from './providerBills'
import Icon from './Icon.vue'
import Overlay from './Overlay.vue'
import SubmitButton from './SubmitButton.vue'
import { useSuccessFeedback } from './useSuccessFeedback'

const props = defineProps<{ current?: ProviderBill; requestedDate?: string }>()
const emit = defineEmits<{ close: []; saved: [bill: ProviderBill]; existing: [date: string] }>()
const filePicker = ref<HTMLInputElement>()
const fixedDate = props.current?.date ?? props.requestedDate
const date = ref(fixedDate ?? shanghaiYesterday())
const lines = ref<ImportLine[]>(props.current ? importedLines(props.current) : [blankLine()])
const empty = ref(false)
const error = ref('')
const conflict = ref('')
const saving = ref(false)
const reading = ref(false)
const { succeeded, showSuccess } = useSuccessFeedback()
const busy = computed(() => saving.value || succeeded.value || reading.value)
const template = computed(() => 'data:application/json;charset=utf-8,' + encodeURIComponent(JSON.stringify({
  provider: 'deepseek', currency: 'CNY', date: date.value,
  lines: [{ modelName: 'deepseek-flash', billedCny: '0.000453', inputTokens: '129', outputTokens: '81' }],
}, null, 2)))

// 新行保持所有数值为空，避免把未填金额当作零元提交。
function blankLine(): ImportLine {
  return { modelName: '', billedCny: '', inputTokens: '', outputTokens: '' }
}

// 更正和补录都核对指定日期，只在文件完整通过校验后更新预览。
async function readFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  reading.value = true
  error.value = conflict.value = ''
  try {
    if (file.size > 1024 * 1024) throw new Error('请上传不超过 1 MB 的单日 JSON 文件。')
    const bill = validateBill(JSON.parse(await file.text()))
    if (fixedDate && fixedDate !== bill.date) throw new Error('文件日期与当前账单日期 ' + fixedDate + ' 不同。')
    date.value = bill.date
    lines.value = bill.lines
    empty.value = false
  } catch (failure) {
    error.value = '文件未载入，表单内容保持不变。' + (failure instanceof SyntaxError ? '请检查 JSON 格式。' : errorMessage(failure))
  } finally { reading.value = false }
}

// 整日提交并保留失败时的表单，版本冲突须重新查看最新账单。
async function save() {
  if (busy.value || (!lines.value.length && !empty.value)) return
  saving.value = true
  error.value = conflict.value = ''
  try {
    const bill = validateBill({ provider: 'deepseek', currency: 'CNY', date: date.value, lines: lines.value })
    const result = await importBill(bill, props.current?.version)
    showSuccess(() => emit('saved', result))
  } catch (failure) {
    error.value = errorMessage(failure)
    if (failure instanceof ApiError && failure.status === 409) conflict.value = date.value
  } finally { saving.value = false }
}
</script>

<template>
  <Overlay v-slot="{ dismiss }" kind="wide" :title="current ? '更正供应商账单' : '导入供应商账单'"
    :locked="busy" @close="emit('close')">
    <form @submit.prevent="save">
      <fieldset :disabled="busy" @input="error = conflict = ''">
        <div class="panel-heading">
          <label>账单日期（上海）<input v-model="date" type="date" required min="1970-01-01" :max="shanghaiYesterday()" :disabled="!!fixedDate"></label>
          <div class="heading-inline">
            <a class="quota-link" :href="template" download="deepseek-bill.json">下载 JSON 模板</a>
            <button type="button" class="secondary" @click="filePicker?.click()"><Icon name="upload" :size="16" />读取 JSON 文件</button>
            <input ref="filePicker" type="file" accept=".json,application/json" hidden @change="readFile">
          </div>
        </div>
        <p v-if="current" class="warning">将用下方全部明细更正 V{{ current.version }}，请保留未修改的模型。历史版本仍可查询。</p>
        <h3>DeepSeek 每日明细</h3>
        <p class="muted field-hint">每个请求模型填一行，费用最多 12 位小数。读取文件会替换表单内容，提交后才会保存。</p>
        <p class="muted field-hint">请移除模板中的示例数据。当天没有供应商明细时，可移除所有行并确认空账单。</p>
        <div v-for="(line, index) in lines" :key="index" class="line">
          <label>请求模型<input v-model.trim="line.modelName" list="bill-models" placeholder="deepseek-flash" required maxlength="128"></label>
          <label>费用（元）<input v-model.trim="line.billedCny" inputmode="decimal" placeholder="0.000453" required></label>
          <label>输入 Token<input v-model.trim="line.inputTokens" inputmode="numeric" placeholder="129" required></label>
          <label>输出 Token<input v-model.trim="line.outputTokens" inputmode="numeric" placeholder="81" required></label>
          <button type="button" class="icon-button" :aria-label="'移除第 ' + (index + 1) + ' 行'"
            @click="lines.splice(index, 1); empty = false"><Icon name="close" :size="16" /></button>
        </div>
        <datalist id="bill-models"><option value="deepseek-flash"/><option value="deepseek-v4-pro"/></datalist>
        <label v-if="!lines.length" class="empty-check">
          <input v-model="empty" type="checkbox" required>我已核实供应商当天无明细，将提交空账单。
        </label>
        <button type="button" class="link-button add" :disabled="lines.length >= 100" @click="lines.push(blankLine())">
          <Icon name="plus" :size="16" />添加模型
        </button>
      </fieldset>
      <p v-if="error" class="error" role="alert">
        {{ error }}
        <button v-if="conflict" type="button" class="quiet" :disabled="busy" @click="emit('existing', conflict)">查看当前账单</button>
      </p>
      <footer class="ledger-actions">
        <button type="button" class="secondary" :disabled="busy" @click="dismiss">取消</button>
        <SubmitButton :pending="saving" :success="succeeded" :disabled="reading || (!lines.length && !empty)"
          pending-label="核对中…" success-label="核对完成">{{ current ? '确认更正' : '导入并核对' }}</SubmitButton>
      </footer>
    </form>
  </Overlay>
</template>

<style scoped>
fieldset { padding: 0; margin: 0; border: 0; min-width: 0; }
.panel-heading { align-items: end; border-bottom: 1px solid var(--line); padding-bottom: var(--gap); }
.line { display: grid; grid-template-columns: 1.4fr 1.1fr 1fr 1fr auto; gap: .75rem; align-items: end; margin-top: 1rem; }
.line button { height: 2.4rem; }
.empty-check { display: flex; align-items: center; margin-top: 1rem; }
.empty-check input { width: 1rem; height: 1rem; accent-color: var(--primary); }
.add { margin-top: .7rem; }
footer { margin-top: 1rem; border-top: 1px solid var(--line); padding-top: 1rem; justify-content: flex-end; }
@media (max-width: 650px) {
  .line { grid-template-columns: repeat(2, minmax(0, 1fr)); padding-top: 1rem; border-top: 1px solid var(--line); }
  .line label:first-child { grid-column: 1 / -1; padding-right: 2.8rem; grid-row: 1; }
  .line button { grid-column: 2; grid-row: 1; justify-self: end; }
  .line label:nth-child(2) { grid-column: 1 / -1; }
}
</style>
