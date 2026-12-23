<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watchEffect } from 'vue'
import { api, ApiError, change, errorMessage } from './api'
import { useRoute } from 'vue-router'
import LiveCall from './LiveCall.vue'
import type { NavEntry } from './main'
import Icon from './Icon.vue'
import Overlay from './Overlay.vue'
import SideNav from './SideNav.vue'
import { setOpen, refreshOpen } from './openDifferences'
import { refreshQuotaBalance, setQuotaBalance } from './quotaState'

const props = defineProps<{ sections: readonly NavEntry[] }>()
const route = useRoute()
const narrow = window.matchMedia('(max-width: 900px)')
const mobile = ref(narrow.matches)
const menu = ref(false)
const collapsed = ref(false)
const ready = ref(false)
const showPassword = ref(false)
const operator = ref('')
const liveModel = ref('')
const username = ref('')
const password = ref('')
const busy = ref(true)
const error = ref('')

const title = computed(() => liveModel.value && route.path === '/demo'
  ? 'AI 调用' : props.sections.find(item => item.path === route.path)?.title)

// 同步浏览器标签，便于在调用、额度和对账窗口之间切换。
watchEffect(() => {
  document.title = (operator.value ? title.value || '工作台' : '登录管理台') + ' · QuotaX'
})

// 在桌面与移动布局间切换时释放导航弹窗。
function resize() {
  mobile.value = narrow.matches
  menu.value = false
}

// 记住本机侧栏的展开偏好，禁用存储时仍可切换。
function toggleSidebar() {
  collapsed.value = !collapsed.value
  try { localStorage.setItem('quotax.collapsed', String(collapsed.value)) } catch { /* 仅本次有效 */ }
}

// 读取登录会话和服务端实际启用的模型，区分演示与付费入口。
async function session() {
  const current = await api<{ username: string; providerType: string; modelName: string | null }>('/session')
  liveModel.value = current.providerType === 'deepseek' ? current.modelName ?? 'DeepSeek' : ''
  operator.value = current.username
  if (!['/', '/reconciliation'].includes(route.path)) void refreshOpen()
  void refreshQuotaBalance()
}

// 页面加载时恢复登录状态，并显示会话检查中发生的其他错误。
onMounted(async () => {
  narrow.addEventListener('change', resize)
  try { collapsed.value = localStorage.getItem('quotax.collapsed') === 'true' } catch { /* 默认展开 */ }
  try { await session() }
  catch (e) {
    if (!(e instanceof ApiError && e.status === 401)) error.value = errorMessage(e)
  } finally { busy.value = false; ready.value = true }
})

// 页面卸载时移除窗口监听。
onUnmounted(() => narrow.removeEventListener('change', resize))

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
  finally { busy.value = false; password.value = ''; showPassword.value = false }
}

// 退出运营会话，并将登录状态切回登录页。
async function logout() {
  busy.value = true
  error.value = ''
  try {
    await change('/session/logout', 'POST')
    operator.value = ''
    menu.value = false
    setOpen(undefined)
    setQuotaBalance(undefined)
  } catch (e) { error.value = errorMessage(e) }
  finally { busy.value = false }
}
</script>

<template>
  <div v-if="operator" class="shell" :class="{ collapsed: collapsed && !mobile }">
    <aside v-if="!mobile" class="sidebar">
      <div class="brand-row">
        <RouterLink v-if="!collapsed" to="/" aria-label="QuotaX 工作台" class="brand">Quota<span>X</span></RouterLink>
        <button type="button" class="icon-button" :aria-expanded="!collapsed"
          :aria-label="collapsed ? '展开侧栏' : '收起侧栏'" :title="collapsed ? '展开侧栏' : '收起侧栏'"
          @click="toggleSidebar"><Icon name="panel" /></button>
      </div>
      <SideNav :sections="sections" :operator="operator" :live-model="liveModel" :collapsed="collapsed"
        :busy="busy" @logout="logout" />
    </aside>
    <template v-else>
      <header class="mobile-bar">
        <button class="icon-button" type="button" aria-label="打开导航" :aria-expanded="menu"
          @click="menu = true"><Icon name="menu" :size="22" /></button>
        <RouterLink to="/" aria-label="QuotaX 工作台" class="brand">Quota<span>X</span></RouterLink>
        <span class="mobile-title">{{ title }}</span>
      </header>
      <Overlay v-if="menu" v-slot="{ dismiss }" title="管理台" kind="menu" @close="menu = false">
        <SideNav :sections="sections" :operator="operator" :live-model="liveModel" :busy="busy"
          @navigate="dismiss" @logout="logout" />
      </Overlay>
    </template>
    <main class="main">
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <LiveCall v-if="liveModel && route.path === '/demo'" :model="liveModel" />
      <RouterView v-else :key="route.path" />
    </main>
  </div>
  <main v-else class="login">
    <div v-if="ready" class="login-card">
      <section class="login-side" aria-hidden="true">
        <div>
          <div class="brand">Quota<span>X</span></div>
          <div class="login-copy">
            <h2>面向多应用的 AI 额度管控与账务对账台</h2>
            <p>统一管理共享额度池、调用预占结算、分时成本估算与每日账单核对。</p>
          </div>
          <div class="login-visual">
            <div class="lv-head"><span>共享额度池</span><strong>预占 · 结算 · 对账</strong></div>
            <div class="lv-bar"><span class="lv-avail" /><span class="lv-held" /></div>
            <div class="lv-rows">
              <div><span>额度预占</span><code>实时冻结与释放</code></div>
              <div><span>成本估算</span><code>峰谷分时单价</code></div>
              <div><span>每日账单</span><code>自动核对与审批</code></div>
            </div>
          </div>
        </div>
        <div class="login-foot">QuotaX Admin Console</div>
      </section>
      <form class="login-form" @submit.prevent="login">
        <div class="brand login-mobile-brand">Quota<span>X</span></div>
        <h1>登录管理台</h1>
        <p class="login-sub muted">使用运营账号进入工作台</p>
        <label>用户名<input v-model.trim="username" name="username" autocomplete="username" placeholder="输入运营账号" required></label>
        <div class="password-field">
          <label for="password">密码</label>
          <input id="password" v-model="password" :type="showPassword ? 'text' : 'password'" name="password"
            autocomplete="current-password" placeholder="输入密码" required>
          <button class="icon-button" type="button" :aria-label="showPassword ? '隐藏密码' : '显示密码'"
            @click="showPassword = !showPassword"><Icon :name="showPassword ? 'hidden' : 'eye'" /></button>
        </div>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <button :disabled="busy">{{ busy ? '正在登录…' : '登录' }}</button>
      </form>
    </div>
    <p v-else role="status" class="muted">正在检查会话…</p>
  </main>
</template>
