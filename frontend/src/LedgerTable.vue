<script setup lang="ts">
import { toRef } from 'vue'
import { formatPoints, type LedgerEntry } from './quota'
import CopyValue from './CopyValue.vue'
import Pager from './Pager.vue'
import { usePages } from './pagination'

const props = defineProps<{ entries: LedgerEntry[]; grantsOnly?: boolean }>()

const { page, size, rows, region, changePage } = usePages(toRef(props, 'entries'))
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
  <div ref="region" class="table-wrap ledger-table" tabindex="0" role="region" :aria-label="grantsOnly ? '发放记录' : '额度流水'">
    <table class="records" :aria-label="grantsOnly ? '发放记录' : '额度流水'">
      <thead>
        <tr>
          <th>入账时间（上海）</th>
          <th v-if="!grantsOnly">类型</th>
          <th>{{ grantsOnly ? '发放操作号' : '关联编号' }}</th>
          <th v-if="grantsOnly" class="num">发放点数</th>
          <th class="num">可用额度（前 → 后）</th>
          <th v-if="!grantsOnly" class="num">冻结额度（前 → 后）</th>
          <th v-if="!grantsOnly" class="num">实扣点数</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="entry in rows" :key="entry.id">
          <td data-label="入账时间（上海）"><time :datetime="entry.bookedAt">{{ dateFormat.format(new Date(entry.bookedAt)) }}</time></td>
          <td v-if="!grantsOnly" data-label="类型"><span class="badge badge-neutral">{{ actionLabels.get(entry.action) ?? entry.action }}</span></td>
          <td :data-label="grantsOnly ? '发放操作号' : '关联编号'">
            <CopyValue :value="entry.reference" :label="grantsOnly ? '操作号' : '关联编号'" compact />
          </td>
          <td v-if="grantsOnly" class="ledger-points" data-label="发放点数">
            <strong class="credit">+{{ formatPoints(BigInt(entry.after.available) - BigInt(entry.before.available)) }}</strong>
          </td>
          <td class="ledger-points" data-label="可用额度">
            <div><span>{{ formatPoints(entry.before.available) }} → </span>
              <strong>{{ formatPoints(entry.after.available) }}</strong></div>
          </td>
          <td v-if="!grantsOnly" class="ledger-points" data-label="冻结额度">
            <div><span>{{ formatPoints(entry.before.held) }} → </span>
              <strong>{{ formatPoints(entry.after.held) }}</strong></div>
          </td>
          <td v-if="!grantsOnly" class="ledger-points" data-label="实扣点数">{{ formatPoints(entry.chargedPoints) }}</td>
        </tr>
      </tbody>
    </table>
  </div>
  <Pager :page="page" :size="size" :total="entries.length" @change="changePage" />
</template>

<style scoped>
.credit { color: var(--success); }
@container (min-width: 716px) {
  td:first-child { width: 21%; }
  time { font-size: .83rem; }
  td:nth-child(2):has(.badge) { width: 5.4rem; }
}
</style>
