<script setup lang="ts">
import { computed } from 'vue'
import type { NavEntry } from './main'
import Icon from './Icon.vue'
import ModelName from './ModelName.vue'
import { openDifferences } from './openDifferences'
import { unreadBudgetAlerts } from './costBudget'
import { quotaBalance } from './quotaState'
import { formatPoints } from './quota'
import { useSelection } from './useSelection'

const navigation = useSelection()

const props = defineProps<{
  sections: readonly NavEntry[]
  operator: string
  liveModel: string
  collapsed?: boolean
  busy: boolean
}>()
defineEmits<{ logout: []; navigate: [] }>()

const groups = computed(() => [...new Set(props.sections.map(entry => entry.group))].map(group => ({
  group,
  links: props.sections.filter(entry => entry.group === group).map(entry => ({
    ...entry, title: props.liveModel && entry.path === '/demo' ? 'AI 调用' : entry.title,
  })),
})))

// 以大整数计算可用与冻结占比，避免超大额度丢失比例精度。
const meter = computed(() => {
  const balance = quotaBalance.value
  if (!balance) return
  const available = BigInt(balance.available)
  const held = BigInt(balance.held)
  const total = available + held
  if (total <= 0n) {
    return { availableText: formatPoints(available), heldText: formatPoints(held), availPct: 0, heldPct: 0, availLabel: '0%' }
  }
  const availTenths = Number((available * 1000n + total / 2n) / total)
  const availPct = Math.min(100, Math.max(0, availTenths / 10))
  const heldPct = held > 0n ? Math.max(2, 100 - availPct) : 0
  return {
    availableText: formatPoints(available),
    heldText: formatPoints(held),
    availPct: heldPct ? Math.min(availPct, 100 - heldPct) : availPct,
    heldPct,
    availLabel: (availTenths / 10).toFixed(availTenths % 10 === 0 ? 0 : 1) + '%',
  }
})
</script>

<template>
  <nav ref="navigation" aria-label="管理台" class="selection" :class="{ mini: collapsed }">
    <div v-for="{ group, links } in groups" :key="group" class="nav-group">
      <div v-if="group" class="nav-label" :aria-hidden="collapsed">{{ group }}</div>
      <RouterLink v-for="link in links" :key="link.path" :to="link.path" :aria-label="link.title"
        :title="collapsed ? link.title : undefined" @click="$emit('navigate')">
        <Icon :name="link.icon" :size="19" />
        <span v-if="!collapsed">{{ link.title }}</span>
        <small v-if="link.path === '/cost-budget' && unreadBudgetAlerts" class="counter">{{
          unreadBudgetAlerts > 99 ? '99+' : unreadBudgetAlerts
        }}</small>
        <small v-if="link.path === '/reconciliation' && openDifferences?.length" class="counter">{{
          openDifferences.length > 99 ? '99+' : openDifferences.length
        }}</small>
      </RouterLink>
    </div>
  </nav>
  <RouterLink v-if="!collapsed && meter" to="/quota" class="quota-meter" @click="$emit('navigate')">
    <div class="quota-meter-head">
      <span>共享额度</span>
      <strong>{{ meter.availableText }} 点</strong>
    </div>
    <div class="quota-meter-bar" aria-hidden="true">
      <span class="quota-meter-avail" :style="{ width: meter.availPct + '%' }" />
      <span v-if="meter.heldPct" class="quota-meter-held" :style="{ width: meter.heldPct + '%' }" />
    </div>
    <div class="quota-meter-foot">
      <span>可用 {{ meter.availLabel }}</span>
      <span>冻结 {{ meter.heldText }}</span>
    </div>
  </RouterLink>
  <div class="identity" :class="{ mini: collapsed }">
    <button type="button" class="account" popovertarget="operator-menu" :aria-label="'账户 ' + operator" :title="operator">
      <span class="avatar">{{ operator.slice(0, 1).toUpperCase() }}</span>
      <span v-if="!collapsed" class="operator">{{ operator }}</span>
      <Icon v-if="!collapsed" name="up" :size="15" />
    </button>
    <div id="operator-menu" popover>
      <strong>{{ operator }}</strong>
      <p v-if="liveModel" class="muted">AI 调用　<ModelName :name="liveModel" provider="deepseek" /></p>
      <p v-else class="muted">本地演示模式</p>
      <button type="button" class="secondary" :disabled="busy" @click="$emit('logout')">
        <Icon name="logout" :size="16" />退出
      </button>
    </div>
  </div>
</template>

<style scoped>
nav { overflow-y: auto; overflow-x: hidden; flex: 1; min-height: 0; padding: 0 .2rem .8rem; scrollbar-width: thin; }
nav::before { border-left: 3px solid var(--brand); }
.nav-group + .nav-group { margin-top: 1.35rem; }
.nav-label { color: var(--subtle); margin-inline: .8rem; font-size: .75rem; font-weight: 500; height: 1.62rem; overflow: hidden; transition: height var(--slide), opacity .15s; }
nav a, .account { display: flex; align-items: center; padding: 0 .8rem; gap: .8rem; min-height: 2.5rem; border-radius: 6px; text-decoration: none; color: #424a57; position: relative; transition: padding var(--slide), color .16s; }
nav a:focus-visible { outline-offset: -2px; }
nav a + a { margin-top: .15rem; }
nav a:hover, .account:hover { background: var(--hover); color: var(--text); }
nav a.router-link-exact-active { color: var(--text); background: transparent; font-weight: 600; }
.counter { margin-left: auto; padding: 0 .4rem; border-radius: 4px; background: var(--danger-soft); color: var(--danger); font-weight: 600; font-size: .75rem; }

.quota-meter {
  display: block; margin: 0 .2rem .75rem; padding: .7rem .78rem;
  border-radius: 6px; background: var(--bg); border: 1px solid var(--line);
  text-decoration: none; color: inherit; transition: border-color .12s;
}
.quota-meter:hover { border-color: var(--line-strong); color: inherit; }
.quota-meter-head { display: flex; justify-content: space-between; align-items: baseline; gap: .4rem; font-size: .75rem; color: var(--muted); margin-bottom: .4rem; }
.quota-meter-head strong { color: var(--text); font-weight: 600; font-size: .8rem; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.quota-meter-bar { display: flex; height: 4px; background: #e3e6eb; overflow: hidden; gap: 1px; }
.quota-meter-avail { background: var(--data); }
.quota-meter-held { background: var(--warning-border); }
.quota-meter-foot { display: flex; justify-content: space-between; gap: .4rem; font-size: .72rem; color: var(--subtle); margin-top: .35rem; }

.identity { margin-top: auto; border-top: 1px solid var(--line); padding-top: .75rem; }
.account { justify-content: flex-start; background: transparent; border: 0; width: 100%; padding: .4rem .65rem; }
.operator { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; margin-right: auto; font-weight: 600; }
.avatar { display: grid; place-items: center; height: 2rem; aspect-ratio: 1; background: #26333e; color: white; border-radius: 50%; font-size: .9rem; }
#operator-menu { position: fixed; inset: auto auto 5rem 1rem; margin: 0; padding: 1rem; width: 210px; border: 1px solid var(--line); border-radius: var(--radius); box-shadow: 0 6px 26px #151d301c; color: var(--text); overflow-wrap: anywhere; }
#operator-menu p { font-size: .8rem; margin: .15rem 0 .8rem; }
#operator-menu button { width: 100%; }
.mini .nav-label { height: 0; opacity: 0; }
.mini .nav-group + .nav-group { margin-top: .7rem; padding-top: .65rem; border-top: 1px solid var(--line); }
.mini a { padding-inline: .6rem 0; }
.mini .account { padding-inline: .4rem 0; }
.mini .counter { position: absolute; top: .2rem; right: .2rem; width: 7px; height: 7px; font-size: 0; padding: 0; background: var(--danger); }
</style>
