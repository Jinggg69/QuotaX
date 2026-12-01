<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, ApiError, change, errorMessage } from './api'

defineProps<{ sections: { path: string; title: string }[] }>()
const operator = ref('')
const username = ref('operator')
const password = ref('')
const busy = ref(true)
const error = ref('')

// 读取已登录运营人员的会话信息。
async function session() {
  operator.value = (await api<{ username: string }>('/session')).username
}

// 页面加载时恢复登录状态，并显示会话检查中发生的其他错误。
onMounted(async () => {
  try { await session() }
  catch (e) {
    if (!(e instanceof ApiError && e.status === 401)) error.value = errorMessage(e)
  } finally { busy.value = false }
})

// 提交登录表单，刷新会话并清除页面中暂存的密码。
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

// 退出运营会话，并将登录状态切回登录页。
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
