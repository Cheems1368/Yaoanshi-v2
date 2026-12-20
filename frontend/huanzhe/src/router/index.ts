import { createRouter, createWebHistory } from '@ionic/vue-router'
import type { RouteRecordRaw } from 'vue-router'
import { authenticatedEntry, refreshCareAccount } from '@/app/careSession'
import TabsPage from '@/modules/app/pages/TabsPage.vue'
import { patientSession } from '@/app/session'
import { httpService } from '@/shared/http/client'

const routes: Array<RouteRecordRaw> = [
  { path: '/family-accounts', component: () => import('@/modules/patient/pages/FamilyAccountsPage.vue'), meta: { requiresAuth: true } },
  {
    path: '/',
    redirect: '/login'
  },
  {
    path: '/login',
    component: () => import('@/modules/auth/pages/LoginPage.vue'),
    meta: { public: true }
  },
  {
    path: '/realname',
    component: () => import('@/modules/auth/pages/RealnamePage.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/questionnaire',
    component: () => import('@/modules/auth/pages/QuestionnairePage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/tabs/',
    component: TabsPage,
    meta: { requiresAuth: true },
    children: [
      {
        path: '',
        redirect: '/tabs/home'
      },
      {
        path: 'home',
        component: () => import('@/modules/patient/pages/HomePage.vue'),
        meta: { requiresAuth: true }
      },
      {
        path: 'medication',
        component: () => import('@/modules/patient/pages/MedicationTabPage.vue'),
        meta: { requiresAuth: true, requiresBinding: true }
      },
      {
        path: 'help-order',
        component: () => import('@/modules/patient/pages/HelpOrderPage.vue'),
        meta: { requiresAuth: true, requiresBinding: true }
      },
      {
        path: 'profile',
        component: () => import('@/modules/patient/pages/ProfilePage.vue'),
        meta: { requiresAuth: true }
      }
    ]
  },
  {
    path: '/tabs/prescription',
    redirect: '/prescription'
  },
  {
    path: '/prescription',
    component: () => import('@/modules/patient/pages/PrescriptionPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/medication-reminder',
    component: () => import('@/modules/patient/pages/MedicationReminderPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/knowledge-assessment',
    component: () => import('@/modules/patient/pages/KnowledgeAssessmentPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/help-order/:id',
    component: () => import('@/modules/patient/pages/HelpOrderDetailPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/medication-record',
    component: () => import('@/modules/patient/pages/MedicationRecordPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/rational-medication',
    component: () => import('@/modules/patient/pages/RationalMedicationPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/education/cards/:id',
    component: () => import('@/modules/patient/pages/EducationCardDetailPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  },
  {
    path: '/drug-detail/:id',
    component: () => import('@/modules/patient/pages/DrugDetailPage.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/drug-category/:id',
    component: () => import('@/modules/patient/pages/DrugCategoryPage.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/ai-assistant',
    component: () => import('@/modules/patient/pages/AiAssistantPage.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/self-reported-medications',
    component: () => import('@/modules/patient/pages/SelfReportedMedicationPage.vue'),
    meta: { requiresAuth: true, requiresBinding: true }
  }
]

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes
})

const offlineRoutes = new Set(['/tabs/home', '/tabs/medication', '/medication-reminder'])

router.beforeEach(async (to, _from, next) => {
  await httpService.restoreSession()
  const loggedIn = patientSession.getGateState().loggedIn
  let account = null
  if (loggedIn && patientSession.getAuthStatus() !== 'offline' && !to.meta?.public) {
    try { account = await refreshCareAccount() }
    catch { next(false); return }
  }
  const gateState = patientSession.getGateState()
  const isPublicRoute = Boolean(to.meta?.public)
  const requiresAuth = Boolean(to.meta?.requiresAuth)
  const requiresBinding = Boolean(to.meta?.requiresBinding)

  if (to.path === '/login' && gateState.loggedIn) {
    if (patientSession.getAuthStatus() === 'offline') { next('/tabs/medication'); return }
    try { next(authenticatedEntry(await refreshCareAccount())) } catch { next(false) }
    return
  }

  if (isPublicRoute) {
    next()
    return
  }

  if (patientSession.getAuthStatus() === 'offline' && !offlineRoutes.has(to.path)) {
    next('/tabs/medication')
    return
  }

  if (requiresAuth && !gateState.loggedIn) {
    next('/login')
    return
  }

  if (account && !account.bound && to.path !== '/family-accounts'
      && (account.accountType === 'FAMILY' || account.pendingInvitationCount > 0)) {
    next('/family-accounts'); return
  }
  if (account?.accountType === 'FAMILY' && to.path === '/realname') {
    next(authenticatedEntry(account)); return
  }
  if (requiresBinding && !gateState.isBound) {
    next(account ? authenticatedEntry(account) : '/realname')
    return
  }

  next()
})

export default router
