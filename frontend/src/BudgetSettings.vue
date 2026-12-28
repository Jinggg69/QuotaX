<script setup lang="ts">
import { computed, ref } from 'vue'
import { ApiError, errorMessage } from './api'
import { yuan } from './analysis'
import { saveBudget, warningAmount, type BudgetReport } from './costBudget'
import { useSuccessFeedback } from './useSuccessFeedback'
import Overlay from './Overlay.vue'
import SubmitButton from './SubmitButton.vue'

const props = defineProps<{ current: BudgetReport['budget']; appId: string | null; appName: string }>()
const emit = defineEmits<{ close: []; saved: [report: BudgetReport]; reload: [] }>()
const amount = ref(props.current?.dailyCny ?? '')
const percent = ref(props.current?.warningPercent ?? 80)
const enabled = ref(props.current?.enabled ?? true)
const saving = ref(false)
const error = ref('')
const conflict = ref(false)
const { succeeded, showSuccess } = useSuccessFeedback()
const busy = computed(() => saving.value || succeeded.value)
const threshold = computed(() => warningAmount(amount.value, percent.value))

// 按打开抽屉时的预算范围提交设置，并发冲突时先载入最新版本。
async function submit() {
  if (busy.value || conflict.value || threshold.value === null) return
  saving.value = true
  error.value = ''
  try {
    const report = await saveBudget({ version: props.current?.version ?? 0, dailyCny: amount.value,
      warningPercent: percent.value, enabled: enabled.value }, props.appId)
    showSuccess(() => emit('saved', report))
  } catch (failure) {
    error.value = errorMessage(failure)
    conflict.value = failure instanceof ApiError && failure.status === 409
  } finally { saving.value = false }
}
</script>

<template>
  <Overlay v-slot="{ dismiss }" title="设置日预算" :locked="busy" @close="emit('close')">
    <form @submit.prevent="submit">
      <p v-if="appId" class="muted">为「{{ appName }}」单独设置日预算，包含上海今天已结算的费用。此设置不改变共享预算。</p>
      <p v-else class="muted">全部应用共享一份 DeepSeek 日预算。修改从上海今天起生效，包含今天已结算的调用。</p>
      <label>日预算（元）
        <input v-model.trim="amount" inputmode="decimal" required placeholder="请输入每日预算" :disabled="busy">
      </label>
      <label>提前提醒（%）
        <input v-model.number="percent" type="number" min="1" max="99" step="1" required :disabled="busy">
      </label>
      <p v-if="amount && threshold === null" class="error" role="alert">预算须大于零，最多 26 位整数和 12 位小数。提醒比例为 1 至 99 的整数。</p>
      <label>预警状态
        <select v-model="enabled" :disabled="busy">
          <option :value="true">启用预警</option><option :value="false">暂停预警</option>
        </select>
      </label>
      <div class="form-surface">
        <p v-if="!enabled">暂停期间不生成新预警，已有记录仍可查看。</p>
        <p v-else-if="threshold !== null">费用达到 <strong>{{ yuan(threshold) }}</strong> 时提醒，达到 <strong>{{ yuan(amount) }}</strong> 时提示预算已用尽。</p>
        <p v-else>设置预算后，费用达到提醒比例或用尽日预算时会收到站内预警。</p>
        <p class="muted field-hint">{{ appId ? '应用预算只检查该应用的估算费用。' : '本地估算和供应商确认费用分别判断。' }}预警不会阻断调用或扣减点数。</p>
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <footer class="ledger-actions">
        <button type="button" class="secondary" :disabled="busy" @click="dismiss">取消</button>
        <button v-if="conflict" type="button" @click="emit('reload')">加载最新配置</button>
        <SubmitButton v-else :pending="saving" :success="succeeded" :disabled="threshold === null"
          pending-label="保存中…" success-label="已保存">保存预算</SubmitButton>
      </footer>
    </form>
  </Overlay>
</template>

<style scoped>
form { display: grid; gap: 1.15rem; }
form .error { margin: 0; }
footer { justify-content: flex-end; }
</style>
