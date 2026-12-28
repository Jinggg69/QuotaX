<script setup lang="ts">
import { yuan } from './analysis'
import { type BillSummary } from './providerBills'
import Icon from './Icon.vue'

defineProps<{ bills: BillSummary[]; previous?: Map<string, number | null> }>()
const emit = defineEmits<{ view: [date: string] }>()
</script>

<template>
  <div class="table-wrap" role="region" aria-label="每日核对结果" tabindex="0">
    <table class="records">
      <thead><tr><th>账单日期</th><th>版本</th><th class="num">供应商费用（元）</th><th>核对状态</th><th class="num">操作</th></tr></thead>
      <tbody>
        <tr v-for="day in bills" :key="day.date">
          <td data-label="账单日期">{{ day.date }}</td>
          <td data-label="版本">
            V{{ day.version }}
            <small v-if="previous" class="muted">{{ previous.get(day.date) === day.version ? '未变化' : '已更新' }}</small>
          </td>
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
</template>
