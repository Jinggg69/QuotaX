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

export const sections = [
  { path: '/', title: '余额与发放', component: Quota },
  { path: '/apps', title: '应用与 Key', component: Apps },
  { path: '/demo', title: '调用演示', component: Demo },
  { path: '/usage', title: '用量与流水', component: Ledger },
  // 按需加载成本分析，避免首屏引入趋势图代码。
  { path: '/cost-analysis', title: '成本分析', component: () => import('./CostAnalysis.vue') },
  { path: '/model-costs', title: '模型成本', component: ModelCosts },
  { path: '/statements', title: '日账单', component: Statements },
  { path: '/reconciliation', title: '对账待办', component: Reconciliation },
]

const router = createRouter({
  history: createWebHistory(),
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
