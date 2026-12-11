import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import Apps from './Apps.vue'
import Ledger from './Ledger.vue'
import Quota from './Quota.vue'
import Statements from './Statements.vue'
import Workspace from './Workspace.vue'
import './style.css'

export const sections = [
  { path: '/', title: '余额与发放', component: Quota },
  { path: '/apps', title: '应用与 Key', component: Apps },
  { path: '/demo', title: '调用演示', component: Workspace },
  { path: '/usage', title: '用量与流水', component: Ledger },
  { path: '/statements', title: '日账单', component: Statements },
  { path: '/reconciliation', title: '对账待办', component: Workspace, endpoint: '/recon-diffs' },
]

const router = createRouter({
  history: createWebHistory(),
  routes: [
    // 将管理台各栏目映射为对应页面路由和组件参数。
    ...sections.map(section => ({
      path: section.path,
      component: section.component,
      props: section.component === Workspace ? {
        title: section.title, endpoint: section.endpoint,
      } : undefined,
    })),
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

createApp(App, { sections }).use(router).mount('#app')
