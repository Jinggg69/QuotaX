<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, ApiError, change, errorMessage } from './api'

defineProps<{ sections: { path: string; title: string }[] }>()
const operator = ref('')
const username = ref('operator')
const password = ref('')
const busy = ref(true)
const error = ref('')

async function session() {
  operator.value = (await api<{ username: string }>('/session')).username
}

onMounted(async () => {
  try { await session() }
  catch (e) {
    if (!(e instanceof ApiError && e.status === 401)) error.value = errorMessage(e)
  } finally { busy.value = false }
})

async function login() {
  busy.value = true
  error.value = ''
  try {
    await change('/session/login', 'POST', new URLSearchParams({
      username: username.value, password: password.value,
    }))
    await session()
  } catch (e) { error.value = errorMessage(e) }
  finally { busy.value = false; password.value = '' }
}

async function logout() {
  busy.value = true
  error.value = ''
  try {
    await change('/session/logout', 'POST')
    operator.value = ''
  } catch (e) { error.value = errorMessage(e) }
  finally { busy.value = false }
}
</script>

<template>
  <div v-if="operator" class="shell">
    <aside class="sidebar">
      <RouterLink to="/" class="brand">Quota<span>X</span></RouterLink>
      <nav aria-label="管理台">
        <RouterLink v-for="section in sections" :key="section.path" :to="section.path">{{ section.title }}</RouterLink>
      </nav>
      <div class="identity">
        <span>{{ operator }}</span>
        <button class="quiet" type="button" :disabled="busy" @click="logout">退出</button>
      </div>
    </aside>
    <main class="main">
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <RouterView :key="$route.path" />
    </main>
  </div>
  <main v-else class="login">
    <form class="login-form" @submit.prevent="login">
      <div class="brand">Quota<span>X</span></div>
      <h1>登录管理台</h1>
      <label>用户名 <input v-model="username" name="username" autocomplete="username" required></label>
      <label>密码 <input v-model="password" type="password" name="password" autocomplete="current-password" required></label>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <button :disabled="busy">登录</button>
    </form>
  </main>
</template>
