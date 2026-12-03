import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/', name: 'home', component: () => import('../views/home/HomeView.vue') },
    { path: '/trade', name: 'trade', component: () => import('../views/trade/TradeView.vue') },
    {
      path: '/portfolio',
      name: 'portfolio',
      component: () => import('../views/portfolio/PortfolioView.vue'),
    },
    {
      path: '/account',
      name: 'account',
      component: () => import('../views/account/AccountView.vue'),
    },
  ],
})

export default router
