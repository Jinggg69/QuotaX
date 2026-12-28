<script setup lang="ts">
import { computed, ref } from 'vue'
import { ApiError, errorMessage } from './api'
import { batchDays, recheckBillBatch, type BillIssue, type RecheckReceipt } from './providerBills'
import Overlay from './Overlay.vue'
import ProviderBillResults from './ProviderBillResults.vue'
import SubmitButton from './SubmitButton.vue'

const props = defineProps<{ days: BillIssue[] }>()
const emit = defineEmits<{ close: []; refresh: []; view: [date: string] }>()
const selected = ref<string[]>([])
const selection = computed(() => props.days.filter(row => selected.value.includes(row.date)))
const versions = computed(() => new Map(props.days.map(row => [row.date, row.version])))
const receipt = ref<RecheckReceipt>()
const saving = ref(false)
const conflict = ref(false)
const error = ref('')

// 限制单次选择数量，超过上限时按检查结果的日期倒序选取最近一批。
function selectBatch() {
  selected.value = props.days.slice(0, batchDays).map(row => row.date)
}

// 版本冲突后退出旧选择并刷新检查结果，防止重复提交过期版本。
function refresh() {
  emit('close')
  emit('refresh')
}

// 只提交明确勾选的账单，成功后保留逐日回执并刷新背景中的账期检查。
async function save() {
  if (saving.value || conflict.value || receipt.value || !selection.value.length) return
  saving.value = true
  error.value = ''
  try {
    receipt.value = await recheckBillBatch(selection.value)
    emit('refresh')
  } catch (failure) {
    conflict.value = failure instanceof ApiError && failure.status === 409
    error.value = errorMessage(failure)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <Overlay v-slot="{ dismiss }" kind="wide" :title="receipt ? '批量重核结果' : '批量重新核对'"
    :locked="saving" @close="emit('close')">
    <template v-if="receipt">
      <h2 role="status">已更新 {{ receipt.updatedCount }} 天，{{ receipt.unchangedCount }} 天未变化</h2>
      <ProviderBillResults :bills="receipt.bills" :previous="versions" @view="emit('view', $event)" />
      <p class="muted field-hint">新版本保留原始供应商明细，仍有差异时请在明细页复核。</p>
      <footer class="ledger-actions"><button @click="dismiss">完成</button></footer>
    </template>
    <form v-else @submit.prevent="save">
      <h2>本地用量变化 · {{ days.length }} 天</h2>
      <p>仅重核选中日期。供应商账单金额保持不变，核对依据发生变化的模型将重新计算差异，原复核记录保留在历史版本中。</p>
      <div class="panel-heading">
        <span class="muted" role="status">已选 {{ selected.length }} 天，每次最多 {{ batchDays }} 天</span>
        <div class="heading-inline">
          <button type="button" class="link-button" :disabled="saving || conflict" @click="selectBatch">
            {{ days.length > batchDays ? '选择最近 ' + batchDays + ' 天' : '全选' }}
          </button>
          <button type="button" class="link-button" :disabled="!selected.length || saving || conflict" @click="selected = []">清空选择</button>
        </div>
      </div>
      <div class="table-wrap" role="region" aria-label="选择重核日期" tabindex="0">
        <table class="records">
          <thead><tr><th>账单日期</th><th>版本</th><th>变化模型</th><th class="num">已结算调用</th><th class="num">未结束调用</th></tr></thead>
          <tbody>
            <tr v-for="row in days" :key="row.date" :class="{ 'row-selected': selected.includes(row.date) }">
              <td data-label="账单日期">
                <label><input v-model="selected" type="checkbox" :value="row.date"
                  :disabled="saving || conflict || (selected.length >= batchDays && !selected.includes(row.date))">{{ row.date }}</label>
              </td>
              <td data-label="版本">V{{ row.version }}</td>
              <td data-label="变化模型"><span>{{ row.models.join('、') }}</span></td>
              <td data-label="已结算调用" class="num">{{ row.settled }}</td>
              <td data-label="未结束调用" class="num">{{ row.pending }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
      <p v-else class="muted field-hint">如果有账单已被其他人更新，整批操作会取消，请重新检查账期。</p>
      <footer class="ledger-actions">
        <button type="button" class="secondary" :disabled="saving" @click="dismiss">取消</button>
        <button v-if="conflict" type="button" @click="refresh">重新检查账期</button>
        <SubmitButton v-else :pending="saving" :success="false" :disabled="!selected.length"
          pending-label="核对中…" success-label="重核完成">确认重核{{ selected.length ? ' ' + selected.length + ' 天' : '' }}</SubmitButton>
      </footer>
    </form>
  </Overlay>
</template>

<style scoped>
.panel-heading { margin: 1.1rem 0 .65rem; font-size: .85rem; }
label { display: inline-flex; align-items: center; min-height: 2.25rem; gap: .65rem; cursor: pointer; white-space: nowrap; }
input[type="checkbox"] { width: 1rem; height: 1rem; margin: 0; accent-color: var(--primary); }
footer { justify-content: flex-end; margin-top: 1rem; padding-top: 1rem; border-top: 1px solid var(--line); }
@container (max-width: 715px) {
  .records tr { padding-inline: .65rem; }
  td span { max-width: 70%; }
}
</style>
