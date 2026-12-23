<script setup lang="ts">
import { isDeepSeekModel } from './model'

defineProps<{ name: string; provider?: string }>()
</script>

<template>
  <span><img v-if="isDeepSeekModel(name, provider)" src="./assets/deepseek.svg" alt="">{{ name }}</span>
</template>

<style scoped>
img { width: 1.35em; height: 1em; margin-right: .32em; vertical-align: -.14em; }
</style>
