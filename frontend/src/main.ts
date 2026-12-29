import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import Apps from './Apps.vue'
import Demo from './Demo.vue'
import Ledger from './Ledger.vue'
import ModelCosts from './ModelCosts.vue'
import Quota from './Quota.vue'
import Reconciliation from './Reconciliation.vue'
import Statements from './Statements.vue'
import './style.css'
import type { IconName } from './icons'

export interface NavEntry {
  path: string
  title: string
  group: string
  icon: IconName
}

export const sections = [
  { path: '/', title: '工作台', group: '', icon: 'home', component: () => import('./Dashboard.vue') },
  { path: '/quota', title: '余额与发放', group: '账户管理', icon: 'wallet', component: Quota },
  { path: '/apps', title: '应用与 Key', group: '账户管理', icon: 'key', component: Apps },
  { path: '/demo', title: '调用演示', group: '调用管理', icon: 'call', component: Demo },
  { path: '/usage', title: '用量与流水', group: '调用管理', icon: 'ledger', component: Ledger },
  { path: '/cost-analysis', title: '成本分析', group: '成本管理', icon: 'trend', component: () => import('./CostAnalysis.vue') },
  { path: '/cost-budget', title: '成本预算', group: '成本管理', icon: 'budget', component: () => import('./CostBudget.vue') },
  { path: '/message-monitor', title: '投递监控', group: '成本管理', icon: 'delivery', component: () => import('./MessageMonitor.vue') },
  { path: '/model-costs', title: '模型成本', group: '成本管理', icon: 'costs', component: ModelCosts },
  { path: '/provider-bills', title: '供应商账单', group: '成本管理', icon: 'compare', component: () => import('./ProviderBills.vue') },
  { path: '/statements', title: '日账单', group: '账务管理', icon: 'bill', component: Statements },
  { path: '/reconciliation', title: '对账待办', group: '账务管理', icon: 'audit', component: Reconciliation },
] as const

const router = createRouter({
  history: createWebHistory(),
  // 切换栏目回到页首，保留查询条件更新时的阅读位置。
  scrollBehavior(to, from, saved) {
    return saved ?? (to.path !== from.path ? { top: 0 } : false)
  },
  routes: [
    // 将管理台各栏目映射为对应页面路由。
    ...sections.map(section => ({
      path: section.path,
      component: section.component,
    })),
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

createApp(App, { sections }).use(router).mount('#app')
