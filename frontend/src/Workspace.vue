<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, ApiError, errorMessage } from './api'

const props = defineProps<{ title: string; endpoint?: string; embedded?: boolean }>()
const status = ref(props.endpoint ? '加载中' : '待接入')
const error = ref('')
const result = ref<unknown>()

// 加载当前业务页面的数据，并区分待接入状态和请求错误。
onMounted(async () => {
  if (!props.endpoint) return
  try {
    result.value = await api(props.endpoint)
    status.value = ''
  } catch (e) {
    if (e instanceof ApiError && e.status === 501) status.value = '待接入'
    else { error.value = errorMessage(e); status.value = '' }
  }
})
</script>

<template>
  <header v-if="!embedded" class="page-title">
    <h1>{{ title }}</h1>
  </header>
  <section class="panel" aria-live="polite">
    <h2 v-if="embedded">{{ title }}</h2>
    <p v-if="status" class="status">{{ status }}</p>
    <p v-else-if="error" class="error">{{ error }}</p>
    <p v-else-if="Array.isArray(result) && result.length === 0">暂无记录</p>
    <pre v-else>{{ JSON.stringify(result, null, 2) }}</pre>
  </section>
</template>
