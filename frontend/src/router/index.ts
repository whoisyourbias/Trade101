import { createRouter, createWebHistory, type RouteLocationNormalized } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { captureAuthLink } from '@/views/auth/useAuthForm'

captureAuthLink()

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/', name: 'home', component: () => import('../views/home/HomeView.vue') },
    { path: '/tutorial', name: 'tutorial', component: () => import('../views/home/TutorialView.vue') },
    { path: '/auth/signup', name: 'signup', component: () => import('../views/auth/SignupView.vue') },
    { path: '/auth/verify-email', name: 'email-verification', component: () => import('../views/auth/EmailVerificationView.vue') },
    { path: '/auth/login', name: 'login', component: () => import('../views/auth/LoginView.vue') },
    { path: '/auth/reset-password', name: 'password-reset', component: () => import('../views/auth/PasswordResetRequestView.vue') },
    { path: '/auth/reset-password/confirm', name: 'password-reset-confirm', component: () => import('../views/auth/PasswordResetConfirmView.vue') },
    { path: '/onboarding/kiwoom', name: 'kiwoom-onboarding', component: () => import('../views/account/KiwoomOnboardingView.vue'), meta: { requiresAuth: true } },
    { path: '/settings/kiwoom', name: 'kiwoom-connection', component: () => import('../views/account/KiwoomConnectionView.vue'), meta: { requiresAuth: true } },
    { path: '/stocks/:stockCode', name: 'stock-detail', component: () => import('../views/trade/StockDetailView.vue'), meta: { requiresAuth: true, requiresConnection: true } },
    { path: '/trade', name: 'trade', component: () => import('../views/trade/TradeView.vue'), meta: { requiresAuth: true, requiresConnection: true } },
    { path: '/portfolio', name: 'portfolio', component: () => import('../views/portfolio/PortfolioView.vue'), meta: { requiresAuth: true, requiresConnection: true } },
    { path: '/tutor', name: 'tutor-home', component: () => import('../views/tutor/TutorHomeView.vue'), meta: { requiresAuth: true } },
    { path: '/tutor/tutorials/:tutorialId', name: 'tutor-tutorial', component: () => import('../views/tutor/TutorTutorialView.vue'), meta: { requiresAuth: true } },
    { path: '/tutor/report', name: 'tutor-report', component: () => import('../views/tutor/TutorReportView.vue'), meta: { requiresAuth: true } },
    { path: '/account', name: 'account', component: () => import('../views/account/AccountView.vue'), meta: { requiresAuth: true, requiresConnection: true } },
  ],
})

/** 로그인 뒤 경로 인자가 필요한 화면으로 돌아가기 위한 쿼리 */
function loginReturnParams(to: RouteLocationNormalized): Record<string, string> {
  if (to.name === 'stock-detail') return { stockCode: String(to.params.stockCode) }
  if (to.name === 'tutor-tutorial') return { tutorialId: String(to.params.tutorialId) }
  return {}
}

router.beforeEach(async (to) => {
  if (!to.meta.requiresAuth) return
  const auth = useAuthStore()
  const session = await auth.refreshForNavigation().catch(() => null)
  if (!session?.authenticated) {
    return { name: 'login', query: { next: String(to.name), ...loginReturnParams(to) } }
  }
  if (to.meta.requiresConnection && session.kiwoomConnectionStatus !== 'CONNECTED') {
    return { name: 'kiwoom-connection' }
  }
})

export default router
