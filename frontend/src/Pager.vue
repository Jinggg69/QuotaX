<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ total: number; page: number; size: number; capped?: boolean }>()
defineEmits<{ change: [page: number] }>()
const pages = computed(() => Math.ceil(props.total / props.size))
</script>

<template>
  <div v-if="pages > 1" class="pager">
    <span>{{ capped ? '最近' : '共' }} {{ total }} 条</span>
    <button type="button" class="quiet" :disabled="page <= 1" @click="$emit('change', page - 1)">上一页</button>
    <span aria-live="polite">{{ page }} / {{ pages }}</span>
    <button type="button" class="quiet" :disabled="page >= pages" @click="$emit('change', page + 1)">下一页</button>
  </div>
</template>
