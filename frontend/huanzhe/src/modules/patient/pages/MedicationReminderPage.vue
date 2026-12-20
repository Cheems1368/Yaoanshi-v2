<template>
  <ion-page>
    <ion-header>
      <ion-toolbar>
        <ion-buttons slot="start">
          <ion-back-button default-href="/tabs/home" />
        </ion-buttons>
        <ion-title>用药提醒</ion-title>
        <ion-buttons slot="end"><ion-button @click="settingsState.settingsOpen = true">提醒设置<span v-if="reminderState.cache.pending.length">（{{ reminderState.cache.pending.length }}）</span></ion-button></ion-buttons>
      </ion-toolbar>
    </ion-header>

    <ion-content class="page-content">
      <ion-refresher slot="fixed" @ionRefresh="handleRefresh($event)">
        <ion-refresher-content></ion-refresher-content>
      </ion-refresher>
      <div class="container">
        <div v-if="offlineMode" class="offline-banner" role="status">
          当前离线，展示 48 小时内的加密缓存；新打卡将在联网后自动同步，已提交记录需联网更正。
        </div>
        <ion-card class="overview-card">
          <ion-card-content class="overview-grid">
            <div class="overview-item">
              <div class="overview-number">{{ tasks.length }}</div>
              <div class="overview-label">今日任务</div>
            </div>
            <div class="overview-divider"></div>
            <div class="overview-item">
              <div class="overview-number overview-number--done">{{ completedCount }}</div>
              <div class="overview-label">已服药</div>
            </div>
            <div class="overview-divider"></div>
            <div class="overview-item">
              <div class="overview-number overview-number--pending">{{ pendingCount }}</div>
              <div class="overview-label">待处理</div>
            </div>
          </ion-card-content>
        </ion-card>

        <ion-card v-if="activePlan" class="plan-card">
          <ion-card-header>
            <ion-card-title>{{ activePlan.planName }}</ion-card-title>
            <ion-card-subtitle>版本 {{ activePlan.versionNo }} · {{ activePlan.status }}</ion-card-subtitle>
          </ion-card-header>
        </ion-card>

        <div v-if="loading" class="loading-state">
          <ion-spinner name="crescent" />
        </div>

        <EmptyState
          v-else-if="!activePlan && tasks.length === 0"
          type="no-plan"
          title="暂无生效用药计划"
          description="等待药师建立计划，或发起求助"
        />

        <EmptyState
          v-else-if="tasks.length === 0"
          type="no-records"
          title="今天没有待执行任务"
        />

        <ion-card v-for="task in tasks" :key="task.id" class="task-card">
          <ion-card-content>
            <div class="task-header">
              <div>
                <div class="task-title">{{ task.drugName }}</div>
                <div class="task-meta">{{ task.dosage }} · {{ formatTime(task.scheduledAt) }}</div>
                <div v-if="task.instructions || task.mealRelation" class="task-extra">
                  {{ task.instructions || task.mealRelation }}
                </div>
                <div
                  v-if="reminderNotice(task)"
                  class="task-reminder"
                  :class="`task-reminder--${task.reminderStage || 'none'}`"
                >
                  {{ reminderNotice(task) }}
                </div>
              </div>
              <ion-badge :color="statusColor(task.status)">{{ statusText(task.status) }}</ion-badge>
            </div>

            <div v-if="task.status !== 'CANCELLED'" class="task-actions">
              <label>实际服药时间（补录可改，北京时间）
                <input v-model="takenAtByTaskId[task.id]" type="datetime-local" />
              </label>
              <input v-model="skipReasonByTaskId[task.id]" placeholder="跳过或漏服原因（选填）" />
              <ion-button
                size="small"
                color="success"
                :disabled="submittingTaskId === task.id"
                @click="saveResult(task, 'TAKEN')"
              >
                已服药
              </ion-button>
              <ion-button
                size="small"
                fill="outline"
                color="warning"
                :disabled="submittingTaskId === task.id"
                @click="saveResult(task, 'MISSED')"
              >
                漏服
              </ion-button>
              <ion-button size="small" fill="outline" color="medium" :disabled="submittingTaskId === task.id" @click="saveResult(task, 'SKIPPED')">跳过</ion-button>
            </div>
          </ion-card-content>
        </ion-card>
      </div>

      <ion-toast :is-open="showToast" :message="toastMessage" :duration="2400" @did-dismiss="showToast = false" />
    </ion-content>
  </ion-page>
</template>

<script setup lang="ts">
import {
  IonBackButton,
  IonBadge,
  IonButtons,
  IonButton,
  IonCard,
  IonCardContent,
  IonCardHeader,
  IonCardSubtitle,
  IonCardTitle,
  IonContent,
  IonHeader,
  IonPage,
  IonRefresher,
  IonRefresherContent,
  IonSpinner,
  IonTitle,
  IonToast,
  IonToolbar,
  onIonViewWillEnter
} from '@ionic/vue'
import { computed, ref, watch } from 'vue'
import { usesNativePatientSession } from '@/utils/patientNative'
import { reminderState as patientReminders } from '@/modules/patient/reminders/patientService'
import { reminderState } from '@/modules/patient/reminders/service'
import { beijingDate, checkinConflictMessage } from '@/modules/patient/reminders/model'
import { appAuthService, medicationService, type DoseTaskDTO, type MedicationPlanDTO } from '@/modules/patient/api/mvp'
import { patientSession } from '@/app/session'
import {
  cacheOfflineAccountType,
  loadMedicationTasks,
  submitOrQueueCheckin,
  toShanghaiIso
} from '@/modules/patient/services/offlineMedication'
import {
  cancelMedicationReminder,
  enableAndScheduleMedicationReminders
} from '@/modules/patient/services/localMedicationReminders'

const settingsState = computed(() => usesNativePatientSession() && currentAccountType.value !== 'FAMILY' ? patientReminders : reminderState)
const currentPatientId = ref<number | null>(null)
const loading = ref(false)
const activePlan = ref<MedicationPlanDTO | null>(null)
const tasks = ref<DoseTaskDTO[]>([])
const currentAccountType = ref('UNKNOWN')
const submittingTaskId = ref<number | null>(null)
const takenAtByTaskId = ref<Record<number, string>>({})
const skipReasonByTaskId = ref<Record<number, string>>({})
const showToast = ref(false)
const toastMessage = ref('')
const offlineMode = ref(false)
let taskRequestEpoch = 0
let taskAccountSubject: string | null = null

const completedCount = computed(() => tasks.value.filter((task) => task.status === 'COMPLETED').length)
const pendingCount = computed(() => tasks.value.filter((task) => !['COMPLETED', 'MISSED', 'SKIPPED', 'CANCELLED'].includes(task.status)).length)

const showMessage = (message: string) => {
  toastMessage.value = message
  showToast.value = true
}

const loadTasks = async () => {
  loading.value = true
  const expectedAccountSubject = patientSession.getAccountSubject()
  const expectedRequestEpoch = ++taskRequestEpoch
  if (taskAccountSubject !== expectedAccountSubject) {
    activePlan.value = null
    tasks.value = []
    offlineMode.value = false
    submittingTaskId.value = null
    taskAccountSubject = expectedAccountSubject
  }
  currentAccountType.value = patientSession.getAccountType() ?? 'UNKNOWN'
  try {
    const [planResponse, taskResponse, accountResponse] = await Promise.all([
      medicationService.getActiveMedicationPlan().catch(() => ({ data: null })),
      loadMedicationTasks(),
      appAuthService.getCurrentAccount().catch(() => ({ data: null }))
    ])
    if (!expectedAccountSubject || patientSession.getAccountSubject() !== expectedAccountSubject
      || expectedRequestEpoch !== taskRequestEpoch) return
    activePlan.value = planResponse.data ?? null
    const today = beijingDate()
    tasks.value = taskResponse.tasks.filter((task) => task.taskDate === today)
    offlineMode.value = taskResponse.offline
    currentPatientId.value = accountResponse.data?.patient?.id ?? null
    const accountType = String((accountResponse.data as any)?.accountType || '').toUpperCase()
    if (accountType) {
      currentAccountType.value = accountType
      patientSession.setAccountType(accountType)
      void cacheOfflineAccountType(accountType, expectedAccountSubject).catch(() => undefined)
    }
    void enableAndScheduleMedicationReminders(taskResponse.tasks, accountType || patientSession.getAccountType() || undefined)
      .then((mode) => { if (mode === 'inexact') showMessage('未授予精确闹钟权限，用药提醒可能延迟') })
      .catch(() => undefined)
    if (!taskResponse.offline) patientSession.setActivePlanStatus(Boolean(planResponse.data))
  } catch (error: any) {
    if (!expectedAccountSubject || patientSession.getAccountSubject() !== expectedAccountSubject
      || expectedRequestEpoch !== taskRequestEpoch) return
    activePlan.value = null
    tasks.value = []
    patientSession.setActivePlanStatus(false)
    showMessage(error?.message || '提醒数据加载失败')
  } finally {
    if (patientSession.getAccountSubject() === expectedAccountSubject
      && expectedRequestEpoch === taskRequestEpoch) loading.value = false
  }
}

const saveResult = async (task: DoseTaskDTO, result: 'TAKEN' | 'MISSED' | 'SKIPPED') => {
  submittingTaskId.value = task.id
  try {
    const outcome = await submitOrQueueCheckin(task, result, {
      actualTakenAt: result === 'TAKEN' ? toShanghaiIso(takenAtByTaskId.value[task.id]) : undefined,
      skipReason: skipReasonByTaskId.value[task.id]
    })
    if (outcome === 'queued') {
      task.status = result === 'TAKEN' ? 'COMPLETED' : result === 'SKIPPED' ? 'SKIPPED' : 'MISSED'
      await cancelMedicationReminder(task.id).catch(() => undefined)
      showMessage('记录已加密保存，将在联网后自动同步')
      return
    }

    showMessage(result === 'TAKEN' ? '已记录为已服药' : result === 'SKIPPED' ? '已记录为跳过' : '已记录为漏服')
    await loadTasks()
  } catch (error) {
    const conflict = checkinConflictMessage(error)
    showMessage(conflict || (error instanceof Error && error.message) || '提交失败')
    if (conflict) await loadTasks()
  } finally {
    submittingTaskId.value = null
  }
}

watch(() => reminderState.cache.window, cached => {
  if (!cached || cached.patientId !== currentPatientId.value) return
  tasks.value = cached.tasks.filter(task => task.taskDate === beijingDate())
  if (cached.planId !== activePlan.value?.id) void loadTasks()
})

const formatTime = (value?: string | null) => {
  if (!value) return '--:--'
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: 'Asia/Shanghai' })
}

const statusText = (status: string) => {
  const map: Record<string, string> = { PENDING: '待执行', COMPLETED: '已服药', MISSED: '漏服', SKIPPED: '跳过', CANCELLED: '已取消' }
  return map[status] || status
}

const statusColor = (status: string) => {
  if (status === 'COMPLETED') return 'success'
  if (status === 'MISSED') return 'danger'
  if (status === 'SKIPPED') return 'warning'
  return 'medium'
}

const formatOverdue = (minutes?: number | null) => {
  const value = Math.max(minutes ?? 0, 0)
  if (value < 60) return `${value} 分钟`
  const hours = Math.floor(value / 60)
  const rest = value % 60
  return rest > 0 ? `${hours} 小时 ${rest} 分钟` : `${hours} 小时`
}

const reminderNotice = (task: DoseTaskDTO) => {
  if (task.reminderStage === 'FAMILY_REMINDER_DUE') {
    if (currentAccountType.value === 'FAMILY') {
      return `已超过 ${formatOverdue(task.overdueMinutes)}，需要你协助记录`
    }
    if (currentAccountType.value === 'PATIENT') {
      return `已超过 ${formatOverdue(task.overdueMinutes)}，待家属协助记录`
    }
    return `已超过 ${formatOverdue(task.overdueMinutes)}，请尽快处理`
  }
  if (task.reminderStage === 'OVERDUE') {
    return `已超过 ${formatOverdue(task.overdueMinutes)}，请尽快记录`
  }
  if (task.reminderStage === 'DUE') {
    return '已到服药时间，请及时记录'
  }
  if (task.reminderStage === 'UPCOMING') {
    return '尚未到服药时间'
  }
  return ''
}

async function handleRefresh(event: CustomEvent) {
  try {
    await loadTasks()
  } finally {
    (event.target as HTMLIonRefresherElement).complete()
  }
}

onIonViewWillEnter(async () => {
  await loadTasks()
})
</script>

<style scoped>
.page-content {
  --background: var(--patient-bg-page);
}

.container {
  padding: var(--patient-space-4);
  display: flex;
  flex-direction: column;
  gap: var(--patient-space-3);
}

.offline-banner {
  padding: var(--patient-space-3);
  border-radius: var(--patient-radius-md);
  color: var(--patient-warning-dark, #8a4b08);
  background: rgba(245, 158, 11, 0.14);
  font-size: var(--patient-font-helper);
  line-height: var(--patient-leading-normal);
}

/* ── 概览卡片 ── */
.overview-card {
  margin: 0;
}

.overview-grid {
  display: flex;
  align-items: center;
  justify-content: space-around;
  padding: var(--patient-space-4) var(--patient-space-3) var(--patient-space-3);
}

.overview-item {
  flex: 1;
  text-align: center;
}

.overview-number {
  font-size: var(--patient-font-page-title);
  font-weight: var(--patient-font-bold);
  line-height: var(--patient-leading-tight);
  color: var(--patient-primary);
}

.overview-number--done {
  color: var(--patient-success);
}

.overview-number--pending {
  color: var(--patient-warning);
}

.overview-label {
  font-size: var(--patient-font-helper);
  color: var(--patient-text-secondary);
  margin-top: var(--patient-space-1);
}

.overview-divider {
  width: 1px;
  height: 40px;
  background: var(--patient-border);
  flex-shrink: 0;
}

/* ── 计划卡片 ── */
.plan-card {
  margin: 0;
}

/* ── 加载状态 ── */
.loading-state {
  padding: var(--patient-space-8) var(--patient-space-4);
  text-align: center;
}

/* ── 任务卡片 ── */
.task-card {
  margin: 0;
}

.task-header {
  display: flex;
  justify-content: space-between;
  gap: var(--patient-space-3);
  align-items: flex-start;
}

.task-title {
  font-size: var(--patient-font-subtitle);
  font-weight: var(--patient-font-bold);
  color: var(--patient-text-primary);
  line-height: var(--patient-leading-tight);
}

.task-meta {
  font-size: var(--patient-font-helper);
  color: var(--patient-text-secondary);
  margin-top: var(--patient-space-1);
  line-height: var(--patient-leading-normal);
}

.task-extra {
  font-size: var(--patient-font-caption);
  color: var(--patient-text-muted);
  margin-top: var(--patient-space-1);
}

.task-reminder {
  margin-top: var(--patient-space-2);
  padding: var(--patient-space-2) var(--patient-space-3);
  border-radius: var(--patient-radius-md);
  font-size: var(--patient-font-helper);
  line-height: var(--patient-leading-normal);
  color: var(--patient-text-primary);
  background: var(--patient-bg-page);
}

.task-reminder--DUE,
.task-reminder--UPCOMING {
  color: var(--patient-text-secondary);
}

.task-reminder--OVERDUE,
.task-reminder--FAMILY_REMINDER_DUE {
  color: var(--patient-warning);
  background: color-mix(in srgb, var(--patient-warning) 12%, var(--patient-bg-card));
}

.task-actions {
  display: flex;
  flex-direction: column;
  gap: var(--patient-space-3);
  margin-top: var(--patient-space-4);
}

.task-actions label {
  min-width: 0;
}

.task-actions input {
  box-sizing: border-box;
  width: 100%;
  min-width: 0;
}
</style>
