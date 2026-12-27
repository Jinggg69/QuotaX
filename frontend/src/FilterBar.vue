<script setup lang="ts">
import { ref, useId } from 'vue'
import Icon from './Icon.vue'

defineProps<{ summary?: string }>()
const opened = ref(false)
const id = useId()
</script>

<template>
  <div class="filters-host" :class="{ opened }">
    <button type="button" class="secondary toggle" :aria-expanded="opened" :aria-controls="id" @click="opened = !opened">
      <Icon name="filter" :size="16" />筛选<span><slot name="summary">{{ summary }}</slot></span>
      <Icon :name="opened ? 'up' : 'down'" :size="16" />
    </button>
    <div :id="id" class="fields form-surface"><slot /></div>
  </div>
</template>

<style scoped>
.filters-host { margin-bottom: var(--gap); }
.fields { padding: 1rem; }
.toggle { display: none; }
@media (max-width: 700px) {
  .toggle { display: flex; width: 100%; }
  .fields { margin-top: .65rem; padding: .8rem; }
  .toggle span { flex: 1; text-align: right; color: var(--muted); white-space: nowrap; text-overflow: ellipsis; overflow: hidden; font-size: .8rem; }
  .filters-host:not(.opened) .fields { display: none; }
}
</style>
