import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      name: 'Dashboard',
      component: () => import('@/views/Dashboard.vue'),
      meta: { title: '仪表盘' }
    },
    {
      path: '/tasks',
      name: 'TaskList',
      component: () => import('@/views/TaskList.vue'),
      meta: { title: '任务管理' }
    },
    {
      path: '/tasks/:id',
      name: 'TaskDetail',
      component: () => import('@/views/TaskDetail.vue'),
      meta: { title: '任务详情' }
    },
    {
      path: '/reports',
      name: 'ReportList',
      component: () => import('@/views/ReportList.vue'),
      meta: { title: '报告查看' }
    },
    {
      path: '/reports/:id',
      name: 'ReportDetail',
      component: () => import('@/views/ReportDetail.vue'),
      meta: { title: '报告详情' }
    }
  ]
})

export default router
