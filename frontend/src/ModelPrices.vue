<script setup lang="ts">
import { computed, ref } from 'vue'
import Overlay from './Overlay.vue'
import Hint from './Hint.vue'
import ModelName from './ModelName.vue'
import { errorMessage } from './api'
import { shanghaiToday } from './billing'
import { addPrice, decimal, type ModelPrice } from './cost'

const props = defineProps<{ prices: ModelPrice[]; models: string[] }>()
const emit = defineEmits<{ published: [] }>()
const draft = ref<ModelPrice>()
const saving = ref(false)
const confirming = ref(false)
const error = ref('')
const published = ref<ModelPrice>()
const today = shanghaiToday()
const tomorrow = new Date(Date.parse(today) + 86400000).toISOString().slice(0, 10)
const current = computed(() => props.models.map(model =>
  props.prices.find(price => price.modelName === model && price.effectiveDate <= today)))
const fields = [
  { label: '命中输入', off: 'offHit', peak: 'peakHit' },
  { label: '未命中输入', off: 'offMiss', peak: 'peakMiss' },
  { label: '输出', off: 'offOutput', peak: 'peakOutput' },
] as const
const pattern = '(0|[1-9][0-9]{0,5})([.][0-9]{1,6})?'

// 复制所选报价，清空来源并要求运营指定新的生效日。
function start(price: ModelPrice) {
  draft.value = { ...price, effectiveDate: '', source: '' }
  published.value = undefined
  error.value = ''
}

// 追加完整的峰谷价格，成功后保留发布回执并重新读取版本列表。
async function publish() {
  if (!draft.value || saving.value) return
  const price = draft.value
  confirming.value = false
  saving.value = true
  error.value = ''
  try {
    await addPrice(price)
    published.value = price
    draft.value = undefined
    emit('published')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>

<template>
  <section class="panel">
    <div class="panel-heading">
      <h2>DeepSeek 价格（元 / 百万 Token）</h2>
      <a class="quota-link" href="https://api-docs.deepseek.com/zh-cn/quick_start/pricing/" target="_blank" rel="noopener">查看官方价格</a>
    </div>
    <p v-if="published" role="status" class="success">已发布 <ModelName :name="published.modelName" /> 的 {{ published.effectiveDate }} 价格版本。</p>
    <form v-if="draft" @submit.prevent="confirming = true">
      <fieldset :disabled="saving">
        <legend>新增版本 · <ModelName :name="draft.modelName" /><Hint text="单价为非负数，整数和小数各最多 6 位。新价格从生效日零点起适用，历史估算保持不变。" /></legend>
        <div class="metadata">
          <label>生效日期（上海）<input v-model="draft.effectiveDate" type="date" required :min="tomorrow" max="2038-12-31"></label>
          <label>价格来源<input v-model.trim="draft.source" required maxlength="128" placeholder="如供应商调价公告"></label>
        </div>
        <div class="rate-grid">
          <div>计费项</div><div>空闲单价</div><div>高峰单价</div>
          <template v-for="field in fields" :key="field.off">
            <div>{{ field.label }}</div>
            <input v-model="draft[field.off]" :aria-label="'空闲' + field.label" :pattern="pattern" title="非负数，整数和小数各最多 6 位" inputmode="decimal" required>
            <input v-model="draft[field.peak]" :aria-label="'高峰' + field.label" :pattern="pattern" title="非负数，整数和小数各最多 6 位" inputmode="decimal" required>
          </template>
        </div>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <div class="ledger-actions">
          <button :disabled="saving">发布价格</button>
          <button type="button" class="secondary" @click="draft = undefined">取消</button>
        </div>
      </fieldset>
    </form>
    <Overlay v-if="confirming && draft" kind="confirm" title="发布价格版本" @close="confirming = false">
      <p>确认发布 <ModelName :name="draft.modelName" /> 在 {{ draft.effectiveDate }} 生效的价格？</p>
      <p class="warning">发布后无法覆盖该版本。已结算调用的历史估算保持不变。</p>
      <div class="ledger-actions">
        <button class="secondary" @click="confirming = false">返回修改</button>
        <button @click="publish">确认发布</button>
      </div>
    </Overlay>
    <div class="table-wrap" role="region" aria-label="价格版本" tabindex="0">
      <table>
        <thead><tr><th>模型 / 生效日</th><th><span class="label-inline">时段<Hint text="上海时间周一至周五 09:00–12:00、14:00–18:00 为高峰，其余为空闲。按生成时间选价（缺失时按发起时间），节假日已维护至 2027 年。" /></span></th><th class="num" v-for="field in fields" :key="field.off">{{ field.label }}</th><th>来源</th><th>操作</th></tr></thead>
        <tbody v-for="price in prices" :class="{ current: current.includes(price) }" :key="price.modelName + price.effectiveDate">
          <tr>
            <td rowspan="2" class="price-model"><ModelName :name="price.modelName" /><p>{{ price.effectiveDate }}
              <span v-if="current.includes(price)" class="badge badge-success">生效中</span>
              <span v-else-if="price.effectiveDate > today" class="badge badge-neutral">待生效</span>
              <span v-else class="muted">历史</span>
            </p></td>
            <td>空闲</td>
            <td class="num" v-for="field in fields" :key="field.off" :data-label="field.label">{{ decimal(price[field.off]) }}</td>
            <td rowspan="2" class="ledger-reference">{{ price.source }}</td>
            <td rowspan="2" class="price-action"><button class="quiet" :disabled="!!draft" @click="start(price)">新增版本</button></td>
          </tr>
          <tr><td>高峰</td><td class="num" v-for="field in fields" :key="field.peak" :data-label="field.label">{{ decimal(price[field.peak]) }}</td></tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
fieldset { margin: 1.4rem 0; padding: 1rem; min-width: 0; border: 1px solid var(--line); display: grid; gap: 1rem; }
legend { padding-inline: .5rem; font-weight: 600; }
.metadata, .rate-grid { display: grid; align-items: center; gap: .75rem; max-width: 40rem; font-size: .9rem; }
.metadata { grid-template-columns: repeat(auto-fit, minmax(min(13rem, 100%), 1fr)); }
.rate-grid { grid-template-columns: auto 1fr 1fr; }
.table-wrap { margin-top: 1.5rem; font-variant-numeric: tabular-nums; }
.success { margin-top: 1rem; color: var(--success); }
.current .price-model { font-weight: 600; border-left: 3px solid var(--data); }
.current .price-model p { font-weight: 400; }
@container (max-width: 750px) {
  table, tbody { display: block; }
  thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  tbody { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .25rem 1rem; padding-block: 1rem; border-top: 1px solid var(--line); }
  tr { display: contents; }
  td { border: 0; padding: .2rem 0; font-size: .85rem; white-space: normal; overflow-wrap: anywhere; }
  .current .price-model { border-left: none; }
  .price-model { grid-area: 1 / 1 / 2 / 3; padding-right: 6rem; font-weight: 600; }
  .price-model p { font-weight: 400; color: var(--muted); }
  .price-action { grid-area: 1 / 2; justify-self: end; }
  .ledger-reference { grid-area: 6 / 1 / 7 / 3; color: var(--muted); }
  tr:first-child td:not([rowspan]) { grid-column: 1; }
  tr:last-child td { grid-column: 2; }
  tr:last-child td:nth-child(1) { grid-row: 2; }
  tr:last-child td:nth-child(2) { grid-row: 3; }
  tr:last-child td:nth-child(3) { grid-row: 4; }
  tr:last-child td:nth-child(4) { grid-row: 5; }
  td[data-label] { display: flex; justify-content: space-between; flex-wrap: wrap; gap: .25rem; }
  td[data-label]::before { content: attr(data-label); color: var(--muted); }
}
</style>
