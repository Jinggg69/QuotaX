import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import Apps from './Apps.vue'
import Workspace from './Workspace.vue'
import './style.css'

export const sections = [
  { path: '/', title: '余额与发放', endpoint: '/quota', detail: '查看共享账户的可用额度、冻结额度和发放记录。' },
  { path: '/apps', title: '应用与 Key' },
  { path: '/demo', title: '调用演示', detail: '成功、明确失败、超时恢复与超额回执。' },
  { path: '/usage', title: '用量与流水', endpoint: '/usage', detail: '按应用和日期查询调用与额度变动。' },
  { path: '/statements', title: '日账单', endpoint: '/statements', detail: '核对上海时间入账日的扣费明细。' },
  { path: '/reconciliation', title: '对账待办', endpoint: '/recon-diffs', detail: '查看差异、关联凭证与复核结果。' },
]

const router = createRouter({
  history: createWebHistory(),
  routes: [
    // 将管理台各栏目映射为对应页面路由和组件参数。
    ...sections.map(section => ({
      path: section.path,
      component: section.path === '/apps' ? Apps : Workspace,
      props: section.path === '/apps' ? undefined : {
        title: section.title, detail: section.detail, endpoint: section.endpoint,
      },
    })),
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

createApp(App, { sections }).use(router).mount('#app')
