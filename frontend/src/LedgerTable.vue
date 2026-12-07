<script setup lang="ts">
import { formatPoints, type LedgerEntry } from './quota'

defineProps<{ entries: LedgerEntry[]; grantsOnly?: boolean }>()

const dateFormat = new Intl.DateTimeFormat('zh-CN', {
  dateStyle: 'medium',
  timeStyle: 'medium',
  timeZone: 'Asia/Shanghai',
  hourCycle: 'h23',
})
const actionLabels = new Map([
  ['GRANT', '发放'],
  ['HOLD', '预占'],
  ['RESERVE', '预占'],
  ['SETTLE', '结算'],
  ['RELEASE', '释放'],
])
</script>

<template>
  <div class="table-wrap ledger-table" tabindex="0" role="region" :aria-label="grantsOnly ? '发放记录' : '额度流水'">
    <table :aria-label="grantsOnly ? '发放记录' : '额度流水'">
      <thead>
        <tr>
          <th v-if="!grantsOnly" scope="col">类型</th>
          <th scope="col">{{ grantsOnly ? '发放操作号' : '关联编号' }}</th>
          <th scope="col">入账时间（上海）</th>
          <th v-if="grantsOnly" scope="col">发放点数</th>
          <th scope="col">可用额度（前 → 后）</th>
          <th v-if="!grantsOnly" scope="col">冻结额度（前 → 后）</th>
          <th v-if="!grantsOnly" scope="col">实扣点数</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="entry in entries" :key="entry.id">
          <td v-if="!grantsOnly">{{ actionLabels.get(entry.action) ?? entry.action }}</td>
          <td class="ledger-reference"><code>{{ entry.reference }}</code></td>
          <td><time :datetime="entry.bookedAt">{{ dateFormat.format(new Date(entry.bookedAt)) }}</time></td>
          <td v-if="grantsOnly" class="ledger-points">
            +{{ formatPoints(BigInt(entry.after.available) - BigInt(entry.before.available)) }}
          </td>
          <td class="ledger-points">
            <span>{{ formatPoints(entry.before.available) }}</span> →
            <strong>{{ formatPoints(entry.after.available) }}</strong>
          </td>
          <td v-if="!grantsOnly" class="ledger-points">
            <span>{{ formatPoints(entry.before.held) }}</span> →
            <strong>{{ formatPoints(entry.after.held) }}</strong>
          </td>
          <td v-if="!grantsOnly" class="ledger-points">{{ formatPoints(entry.chargedPoints) }}</td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
