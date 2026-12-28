<script setup lang="ts">
import { computed, ref } from 'vue'
import { downloadCsv } from './csv'
import { billIssuesCsv } from './providerBillReports'
import { auditLabels, type BillAudit, type BillIssue } from './providerBills'
import Icon from './Icon.vue'

const props = defineProps<{ report: BillAudit }>()
const emit = defineEmits<{ list: []; handle: [row: BillIssue]; batch: [days: BillIssue[]] }>()
const selected = ref<BillIssue['issue'] | ''>('')
const rows = computed(() => props.report.issues.filter(row => !selected.value || row.issue === selected.value))
const changed = computed(() => rows.value.filter(row => row.issue === 'CHANGED'))
const actions = { MISSING: '补录账单', CHANGED: '查看并重核', OPEN: '查看差异' }

// 以当前筛选的问题日生成清单，未导入日期不补版本号。
function exportIssues() {
  if (!rows.value.length) return
  const { startDate, endDate } = props.report
  const kind = selected.value ? '-' + selected.value.toLowerCase() : ''
  downloadCsv(`provider-issues-${startDate}-${endDate}${kind}.csv`, billIssuesCsv(rows.value))
}
</script>

<template>
  <section aria-label="账期检查结果">
    <div class="panel-heading">
      <div>
        <h2 role="status">账期检查 · {{ report.issues.length }} 天需处理</h2>
        <p class="muted field-hint">
          <span class="range">{{ report.startDate }} 至 {{ report.endDate }}</span>
          <span>有本地调用 {{ report.usageDays }} 天，已导入账单 {{ report.importedDays }} 天</span>
        </p>
      </div>
      <div class="heading-inline">
        <select v-if="report.issues.length" v-model="selected" aria-label="按问题筛选">
          <option value="">全部问题（{{ report.issues.length }}）</option>
          <option v-for="(label, key) in auditLabels" :key="key" :value="key">
            {{ label }}（{{ report.issues.filter(row => row.issue === key).length }}）
          </option>
        </select>
        <button v-if="changed.length > 1" class="secondary" @click="emit('batch', changed)">批量重核</button>
        <button v-if="rows.length" class="link-button" @click="exportIssues">导出问题 CSV</button>
        <button class="link-button" @click="emit('list')">返回账单列表</button>
      </div>
    </div>
    <div v-if="!rows.length" class="empty">
      <Icon name="check" :size="30" />
      <h3>{{ selected ? '没有此类问题' : '这个账期未发现待处理问题' }}</h3>
      <p v-if="selected"><button class="link-button" @click="selected = ''">查看全部问题</button></p>
      <p v-else>没有本地调用、也没有导入账单的日期不计为漏账。</p>
    </div>
    <div v-else class="table-wrap" role="region" aria-label="需处理的账单日期" tabindex="0">
      <table class="records">
        <thead><tr>
          <th>账单日期</th><th>问题</th><th>涉及模型</th>
          <th class="num">已结算调用</th><th class="num">未结束调用</th><th class="num">操作</th>
        </tr></thead>
        <tbody>
          <tr v-for="row in rows" :key="row.date">
            <td data-label="账单日期">{{ row.date }} <small v-if="row.version" class="muted">V{{ row.version }}</small></td>
            <td data-label="问题" :class="{ missing: row.issue === 'MISSING' }">{{ auditLabels[row.issue] }}</td>
            <td data-label="涉及模型"><span>{{ row.models.join('、') }}</span></td>
            <td data-label="已结算调用" class="num">{{ row.settled }}</td>
            <td data-label="未结束调用" class="num">{{ row.pending }}</td>
            <td data-label="操作" class="num">
              <button class="link-button" :aria-label="actions[row.issue] + ' ' + row.date" @click="emit('handle', row)">
                {{ actions[row.issue] }}<Icon name="right" :size="14" />
              </button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p class="muted field-hint">仅检查已结束的上海自然日，排除 Mock 和已释放调用。用量变化时先重新核对，再复核差异。检查不会改写账单。</p>
  </section>
</template>

<style scoped>
.heading-inline { gap: 1rem; }
.field-hint span { display: inline-block; }
.range { margin-right: 1rem; }
select { width: auto; font-size: .85rem; }
.missing { color: var(--danger); }
small { font-size: .76rem; }
.empty { border-block: 1px solid var(--line); }
.empty h3 { margin: .8rem 0 .35rem; color: var(--text); }
@container (min-width: 716px) {
  table { table-layout: fixed; }
  th:nth-child(1) { width: 19%; }
  th:nth-child(2) { width: 16%; }
  th:nth-child(4), th:nth-child(5) { width: 13%; }
  th:last-child { width: 8rem; }
}
@container (max-width: 715px) {
  td span { max-width: 70%; }
}
</style>
