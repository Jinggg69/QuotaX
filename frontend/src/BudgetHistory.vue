<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { yuan } from './analysis'
import { errorMessage } from './api'
import { formatShanghaiTime } from './billing'
import { fetchBudgetHistory, type BudgetChange } from './costBudget'
import Overlay from './Overlay.vue'

const props = defineProps<{ throughVersion?: number; appId: string | null; appName: string }>()
const emit = defineEmits<{ close: [] }>()
const records = ref<BudgetChange[]>([])
const nextVersion = ref<number | null | undefined>(props.throughVersion)
const request = new AbortController()
const loading = ref(false)
const error = ref('')

// 在同一预算范围内追加更早的记录，重试时继续使用上次成功返回的版本上界。
async function load() {
  if (loading.value || nextVersion.value === null) return
  loading.value = true
  error.value = ''
  try {
    const page = await fetchBudgetHistory(nextVersion.value, request.signal, props.appId)
    records.value.push(...page.records)
    nextVersion.value = page.nextVersion
  } catch (failure) {
    if (!request.signal.aborted) error.value = errorMessage(failure)
  } finally { loading.value = false }
}

// 从预警打开时只回看关联版本及更早的记录。
onMounted(load)
// 关闭后停止加载历史版本。
onBeforeUnmount(() => request.abort())
</script>

<template>
  <Overlay title="预算设置记录" kind="wide" @close="emit('close')">
    <p class="muted intro">
      <strong>{{ appId ? appName : '共享预算' }}</strong>　
      <template v-if="throughVersion">显示预警关联的 V{{ throughVersion }} 及更早版本。</template>
      每次变更从设置当天生效，历史日期按当天最后一个版本统计。
    </p>
    <div v-if="records.length" class="table-wrap" tabindex="0" role="region" aria-label="日预算变更">
      <table class="records">
        <thead><tr>
          <th>版本 / 生效日</th><th class="num">日预算</th><th class="num">提醒比例</th><th>预警状态</th><th>设置人 / 时间（上海）</th>
        </tr></thead>
        <tbody>
          <tr v-for="row in records" :key="row.budget.version">
            <td data-label="版本 / 生效日">
              <div>V{{ row.budget.version }}<small class="muted">{{ row.budget.effectiveDay }}</small></div>
            </td>
            <td data-label="日预算" class="num">
              <div>{{ yuan(row.budget.dailyCny) }}
                <small v-if="row.previousDailyCny !== null && row.previousDailyCny !== row.budget.dailyCny" class="muted">原为 {{ yuan(row.previousDailyCny) }}</small>
              </div>
            </td>
            <td data-label="提醒比例" class="num">
              <div>{{ row.budget.warningPercent }}%
                <small v-if="row.previousWarningPercent !== null && row.previousWarningPercent !== row.budget.warningPercent" class="muted">原为 {{ row.previousWarningPercent }}%</small>
              </div>
            </td>
            <td data-label="预警状态">
              <div :class="row.budget.enabled ? 'active' : 'muted'">
                {{ row.budget.enabled ? '已启用' : '已暂停' }}
                <small v-if="row.previousEnabled === null" class="muted">首次设置</small>
                <small v-else-if="row.previousEnabled !== row.budget.enabled" class="muted">{{ row.previousEnabled ? '原为启用' : '原为暂停' }}</small>
              </div>
            </td>
            <td data-label="设置人 / 时间">
              <div>{{ row.budget.operatorName }}<small class="muted">{{ formatShanghaiTime(row.budget.updatedAt) }}</small></div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }} <button class="quiet" @click="load">重试</button></p>
    <p v-else-if="loading" class="muted" role="status">正在加载设置记录…</p>
    <p v-else-if="!records.length" class="empty">暂无预算设置记录。</p>
    <button v-else-if="nextVersion" class="quiet" @click="load">加载更早记录</button>
  </Overlay>
</template>

<style scoped>
.intro, .table-wrap { margin-bottom: 1rem; }
.intro { font-size: .86rem; }
.active { color: var(--success); }
small { display: block; margin-top: .2rem; font-size: .78rem; }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th:first-child { width: 17%; }
  th:nth-child(2) { width: 24%; }
  th:nth-child(3), th:nth-child(4) { width: 15%; }
}
</style>
