<script setup lang="ts">
import type { AppTotal } from './billing'
import { formatPoints } from './quota'

defineProps<{ items: AppTotal[]; names: Map<string, string> }>()
</script>

<template>
  <div class="table-wrap sub-table" tabindex="0" role="region" aria-label="按应用汇总">
    <table class="records" aria-label="按应用汇总">
      <thead>
        <tr>
          <th>应用</th>
          <th class="num">结算笔数</th>
          <th class="num">输入 Token</th>
          <th class="num">输出 Token</th>
          <th class="num">实扣点数</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="item in items" :key="item.appId">
          <td data-label="应用">{{ names.get(item.appId) || item.appId }}</td>
          <td class="num" data-label="结算笔数">{{ item.count.toLocaleString('zh-CN') }}</td>
          <td class="num" data-label="输入 Token">{{ item.inputTokens.toLocaleString('zh-CN') }}</td>
          <td class="num" data-label="输出 Token">{{ item.outputTokens.toLocaleString('zh-CN') }}</td>
          <td class="num" data-label="实扣点数"><strong>{{ formatPoints(item.chargedPoints) }}</strong></td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
