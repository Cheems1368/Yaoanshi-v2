<template>
  <main class="mobile-workorders">
    <header class="mobile-header">
      <div>
        <p>药按时 · 药师端</p>
        <h1>{{ selectedOrder ? '工单详情' : '工单工作台' }}</h1>
      </div>
      <div class="header-actions">
        <el-button circle :icon="Refresh" :loading="loading || detailLoading" aria-label="刷新" @click="refreshAll" />
        <el-button circle :icon="User" aria-label="账号与提醒" @click="accountVisible = true" />
      </div>
    </header>

    <p v-if="isNative" :class="['connection-status', { 'connection-status--offline': connection !== 'connected' }]">{{ connectionLabel }}</p>
    <el-alert v-if="isNative && !notificationsEnabled" title="系统通知已关闭，请在手机设置中开启药师端的通知、声音和振动。" type="warning" :closable="false" />
    <el-alert v-else-if="isNative && !soundEnabled" title="手机处于静音、勿扰或通知无声状态，请检查系统提醒设置。" type="warning" :closable="false" />

    <nav v-if="!selectedOrder" class="status-filters" aria-label="工单状态">
      <button v-for="tab in tabs" :key="tab.key" type="button" :class="{ active: filter === tab.key }" @click="changeFilter(tab.key)">
        {{ tab.label }}<span v-if="unreadTab(tab.key)" class="unread-dot" aria-label="有新动态"></span>
      </button>
    </nav>

    <div v-if="notificationHint" class="notification-hint">{{ notificationHint }}</div>

    <section v-if="!selectedOrder" class="order-list">
      <el-alert v-if="listError" :title="listError" type="error" :closable="false"><el-button text @click="loadOrders()">重试</el-button></el-alert>
      <el-skeleton v-if="loading && !orders.length" :rows="6" animated />
      <el-empty v-else-if="orders.length === 0" description="暂无待处理工单" />
      <button
        v-for="order in orders"
        v-else
        :key="order.id"
        class="order-card"
        type="button"
        @click="selectOrder(order.id)"
      >
        <div class="order-card__top">
          <strong><span v-if="unread.has(order.id)" class="unread-dot"></span>{{ order.title }}</strong>
          <el-tag :type="statusTagType(order.status)" size="small">{{ statusText(order.status, 'pharmacist', order.requiresOfflineEmergency) }}</el-tag>
        </div>
        <OrderPriority :order="order" />
        <OrderServiceInfo v-if="!order.requiresOfflineEmergency" :order="order" compact />
        <p>{{ order.description || order.title }}</p>
        <span>{{ order.patientName || '患者' }} · {{ categoryText(order.category) }} · {{ formatDate(order.createdAt) }}</span>
      </button>
      <el-button v-if="orders.length < total" :loading="loading" @click="loadOrders(true)">加载更多（{{ orders.length }}/{{ total }}）</el-button>
    </section>

    <section v-else class="order-detail">
      <el-button text :icon="ArrowLeft" class="back-button" @click="router.push('/mobile/workorders')">返回列表</el-button>
      <el-alert v-if="detailError" :title="detailError" type="error" :closable="false"><el-button text @click="loadDetail()">重试</el-button></el-alert>

      <el-skeleton v-if="detailLoading && !detail" :rows="8" animated />
      <template v-else-if="detail">
        <article class="detail-summary">
          <div class="detail-summary__top">
            <h2>{{ detail.title }}</h2>
            <el-tag :type="statusTagType(detail.status)">{{ statusText(detail.status, 'pharmacist', detail.requiresOfflineEmergency) }}</el-tag>
          </div>
          <p class="detail-meta">{{ categoryText(detail.category) }} · {{ formatDate(detail.createdAt) }}</p>
          <p v-if="detail.description" class="detail-description">{{ detail.description }}</p>
          <OrderServiceInfo :order="detail" />
        </article>
        <EmergencyArchiveAction v-if="detail.requiresOfflineEmergency" :key="detail.id" :order="detail" @refresh="refreshAll" />

        <details v-if="detail.patientContext" class="patient-context" open>
          <summary>患者资料与当前用药</summary>
          <dl class="patient-fields">
            <div><dt>患者</dt><dd>{{ detail.patientContext.name || '未填写' }} · {{ genderText(detail.patientContext.gender) }} · {{ detail.patientContext.age == null ? '年龄未填写' : `${detail.patientContext.age}岁` }}</dd></div>
            <div><dt>诊断</dt><dd>{{ detail.patientContext.primaryDiseaseName || '未填写' }}</dd></div>
            <div><dt>病史</dt><dd>{{ detail.patientContext.medicalHistorySummary || '未填写' }}</dd></div>
            <div><dt>药物过敏</dt><dd>{{ detail.patientContext.drugAllergy || '未填写' }}</dd></div>
            <div><dt>食物过敏</dt><dd>{{ detail.patientContext.foodAllergy || '未填写' }}</dd></div>
          </dl>
          <h4>正式生效计划</h4>
          <p v-if="!detail.patientContext.activePlanItems?.length" class="muted">暂无正式生效计划</p>
          <div v-for="med in detail.patientContext.activePlanItems" :key="med.id" class="medication-row">
            <strong>{{ med.drugName }}</strong><span>{{ med.dosage || '剂量未填写' }} · {{ frequencyText(med.frequencyCode) }}</span><p v-if="med.instructions">{{ med.instructions }}</p>
          </div>
          <h4>患者自报药物</h4>
          <p v-if="!detail.patientContext.selfReportedMedications?.length" class="muted">暂无在用或待确认的自报药</p>
          <div v-for="med in detail.patientContext.selfReportedMedications" :key="med.id" class="medication-row">
            <strong>{{ med.drugName }} <el-tag size="small" :type="med.status === 'PENDING' ? 'warning' : 'success'">{{ med.status === 'PENDING' ? '待确认' : '已确认自报药' }}</el-tag></strong>
            <span>{{ med.dosage || '剂量未填写' }}</span><p v-if="med.instructions">{{ med.instructions }}</p>
          </div>
        </details>

        <SelfReportedMedicationsPanel v-if="detail.category === 'NEW_MEDICATION_REVIEW'" :key="detail.id" :order-id="detail.id" :patient-id="detail.patientId" :detail="detail" mobile :readonly="!canHandle" @pending="specialPending = $event" @refresh="refreshAll" />

        <article class="timeline">
          <h3>会话记录</h3>
          <div v-for="event in detail.events || []" :key="event.id" class="timeline-item">
            <div class="timeline-item__head">
              <strong>{{ eventText(event.eventType) }}</strong>
              <span>{{ formatDate(event.eventAt) }}</span>
            </div>
            <p class="timeline-operator">{{ event.operatorName || event.operatorType }}</p>
            <p v-if="event.content" class="timeline-content">{{ eventContent(event) }}</p>
            <el-tag v-if="event.decisionResult" :type="event.decisionResult === 'ADOPTED' ? 'success' : 'info'">医生{{ event.decisionResult === 'ADOPTED' ? '采纳' : '不采纳' }}</el-tag>
            <div v-if="event.attachments?.length" class="attachment-grid">
              <template v-for="attachment in event.attachments" :key="attachment.fileAssetId">
                <el-image
                  v-if="attachment.attachmentType !== 'AUDIO' && attachmentMedia.get(attachment.downloadUrl)?.url"
                  :src="attachmentMedia.get(attachment.downloadUrl)?.url" :alt="attachment.originalFilename" fit="cover"
                  :preview-src-list="[attachmentMedia.get(attachment.downloadUrl)?.url]" preview-teleported
                />
                <div v-else-if="attachment.attachmentType === 'AUDIO'" class="audio-attachment">
                  <div class="audio-attachment__player">
                    <audio v-if="attachmentMedia.get(attachment.downloadUrl)?.url" :src="attachmentMedia.get(attachment.downloadUrl)?.url" controls preload="metadata" />
                    <span>{{ attachment.durationSeconds || 1 }}″</span>
                  </div>
                  <p v-if="attachment.voiceTranscript?.text">转写：{{ attachment.voiceTranscript.text }}</p>
                  <p v-else class="audio-attachment__muted">{{ voiceStatusText(attachment.voiceTranscript?.status) }}</p>
                  <el-button
                    v-if="attachment.id && canTranscribe(attachment)"
                    size="small"
                    plain
                    :loading="transcribingId === attachment.id"
                    @click="transcribeAttachment(attachment.id)"
                  >
                    {{ transcriptActionText(attachment.voiceTranscript?.status) }}
                  </el-button>
                </div>
                <span v-if="attachmentMedia.get(attachment.downloadUrl)?.failed">附件暂不可用</span>
              </template>
            </div>
          </div>
        </article>

        <section v-if="!detail.requiresOfflineEmergency" class="mobile-actions">
          <p v-if="!canHandle" class="muted">{{ ['WAITING_DOCTOR', 'DOCTOR_IN_PROGRESS'].includes(detail.status) ? '医生处理中，可在这里查看后续结论。' : '工单已结束，当前为只读记录。' }}</p>
          <div class="action-buttons">
            <el-button v-for="action in actions" :key="action.key" :type="action.key === 'reject' ? 'danger' : action.key === 'reply' ? 'primary' : 'default'" :disabled="submitting" @click="chooseAction(action.key)">{{ action.label }}</el-button>
          </div>
          <form v-if="activeAction" @submit.prevent="submitAction">
            <h4>{{ actionTitle }}</h4>
            <el-input v-model="formText" type="textarea" :rows="4" :placeholder="activeAction === 'reply' ? '请输入给患者的回复' : activeAction === 'reject' ? '请填写驳回原因' : '处理说明（可选）'" />
            <p v-if="actionError" class="action-error">{{ actionError }}</p>
            <div class="action-footer"><el-button :disabled="submitting" @click="activeAction = ''">收起</el-button><el-button native-type="submit" type="primary" :loading="submitting" :disabled="!canSubmit">确认提交</el-button></div>
          </form>
        </section>
      </template>
    </section>
    <el-dialog v-model="accountVisible" title="账号与提醒" width="90%">
      <p>{{ userStore.userInfo.name || '药师' }}（{{ userStore.userInfo.username }}）</p>
      <p v-if="isNative">{{ connectionLabel }}</p><p>手机仅处理工单；患者资料及正式用药计划在电脑维护。</p>
      <p v-if="isNative">若有通知但无声，请检查系统中本应用的“发声权限”，以及系统“响铃时振动”。</p>
      <el-button type="danger" plain :loading="logoutLoading" @click="logout">退出当前手机登录</el-button>
    </el-dialog>
  </main>
</template>

<script setup>
import { useAttachmentMedia } from '@/utils/attachmentMedia'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Refresh, User } from '@element-plus/icons-vue'
import { App as CapacitorApp } from '@capacitor/app'
import { useUserStore } from '@/store/user'
import { isNative, pharmacistNative } from '@/utils/native'
import { ElMessage } from 'element-plus'
import {
  claimWorkOrder,
  closeWorkOrder,
  escalateWorkOrder,
  getWorkOrderDetail,
  getWorkOrders,
  rejectWorkOrder,
  replyWorkOrder,
  transcribeWorkOrderAttachment
} from '@/modules/pharmacist/api/workorders'
import { ADMIN_NOTIFICATION_EVENT } from '@/utils/adminNotifications'
import { categoryText, eventContent, eventText, formatDate, statusTagType, statusText } from '@/views/workorders/composables/useWorkOrders'
import SelfReportedMedicationsPanel from '@/views/workorders/components/SelfReportedMedicationsPanel.vue'
import OrderPriority from '@/views/workorders/components/OrderPriority.vue'
import OrderServiceInfo from '@/views/workorders/components/OrderServiceInfo.vue'
import EmergencyArchiveAction from '@/views/workorders/components/EmergencyArchiveAction.vue'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const tabs = [{ key: 'todo', label: '待处理', status: 'SUBMITTED,PHARMACIST_IN_PROGRESS' }, { key: 'doctor', label: '等医生', status: 'WAITING_DOCTOR,DOCTOR_IN_PROGRESS' }, { key: 'done', label: '已结束', status: 'CLOSED,REJECTED' }]
const filter = ref('todo')
const pageNo = ref(1)
const total = ref(0)
const listError = ref('')
const detailError = ref('')
const accountVisible = ref(false)
const logoutLoading = ref(false)
const connection = ref('connecting')
const notificationsEnabled = ref(true)
const soundEnabled = ref(true)
const specialPending = ref(true)
const unread = reactive(new Map())
const drafts = reactive({})
const activeAction = ref('')
const submitting = ref(false)
const actionError = ref('')
const listeners = []
let listVersion = 0
let detailVersion = 0
let hintTimer
let disposed = false

const orders = ref([])
const loading = ref(false)
const selectedOrder = computed(() => Number(route.params.id) || null)
const detail = ref(null)
const attachmentMedia = useAttachmentMedia(() => detail.value?.id === selectedOrder.value
  ? (detail.value.events || []).flatMap(event => event.attachments || []) : [])
const detailLoading = ref(false)
const notificationHint = ref('')
const transcribingId = ref(null)

const canHandle = computed(() => !detail.value?.requiresOfflineEmergency && ['SUBMITTED', 'PHARMACIST_IN_PROGRESS'].includes(detail.value?.status))
const actions = computed(() => {
  if (!canHandle.value) return []
  const list = detail.value.status === 'SUBMITTED' ? [{ key: 'claim', label: '认领' }] : []
  list.push({ key: 'reply', label: '回复' })
  if (detail.value.category !== 'NEW_MEDICATION_REVIEW') list.push({ key: 'escalate', label: '升级医生' })
  if (detail.value.status === 'PHARMACIST_IN_PROGRESS' && !(detail.value.category === 'NEW_MEDICATION_REVIEW' && specialPending.value)) list.push({ key: 'reject', label: '驳回' }, { key: 'close', label: '关闭' })
  return list
})
const actionTitle = computed(() => actions.value.find((item) => item.key === activeAction.value)?.label || '尚未提交的内容')
const formText = computed({
  get: () => drafts[selectedOrder.value]?.[activeAction.value] || '',
  set: (text) => { drafts[selectedOrder.value] ||= {}; drafts[selectedOrder.value][activeAction.value] = text }
})
const canSubmit = computed(() => actions.value.some((item) => item.key === activeAction.value) && (!['reply', 'reject'].includes(activeAction.value) || formText.value.trim()))
const connectionLabel = computed(() => ({ connected: '正在接收工单', connecting: '正在连接工单服务', disconnected: '连接中断，恢复后将补收消息', stopped: '工单接收已停止' }[connection.value] || '正在连接工单服务'))
const genderText = (value) => ({ MALE: '男', FEMALE: '女', 男: '男', 女: '女', OTHER: '其他', UNKNOWN: '性别未填写' }[value] || '性别未填写')
const frequencyText = (value) => ({ QD: '每日一次', BID: '每日两次', TID: '每日三次', QID: '每日四次', QN: '每晚一次', PRN: '按需使用' }[value] || value || '频次未填写')
const unreadTab = (key) => [...unread.values()].some((type) => (type === 'HELP_ORDER_DOCTOR_DECISION' ? 'done' : 'todo') === key)
function errorMessage(error, fallback) {
  const code = error.code || error.response?.data?.code
  const messages = { 40010: '你已无权处理此工单，请刷新列表。', 40011: '工单状态已变化，请检查最新状态；输入内容已保留。', 40019: '登录已过期，请重新登录。', 40027: '工单不存在或已无法查看。' }
  const message = error.response?.data?.msg || error.message || ''
  return messages[code] || (/[\u4e00-\u9fa5]/.test(message) ? message : fallback)
}

function changeFilter(key) { filter.value = key; void loadOrders() }

async function loadOrders(append = false) {
  const version = ++listVersion
  const nextPage = append ? pageNo.value + 1 : 1
  loading.value = true
  listError.value = ''
  try {
    const response = await getWorkOrders({ status: tabs.find((tab) => tab.key === filter.value).status, pageNo: nextPage, pageSize: 20 })
    if (version !== listVersion || disposed) return
    orders.value = append ? [...orders.value, ...(response.data?.list || [])] : response.data?.list || []
    total.value = response.data?.total || 0
    pageNo.value = nextPage
  } catch (error) {
    if (version === listVersion) listError.value = errorMessage(error, '工单加载失败，请重试')
  } finally {
    if (version === listVersion) loading.value = false
  }
}

async function selectOrder(id) {
  await router.push(`/mobile/workorders/${id}`)
}

async function loadDetail(id = selectedOrder.value) {
  if (!id) return
  const version = ++detailVersion
  detailLoading.value = true
  detailError.value = ''
  try {
    const response = await getWorkOrderDetail(id)
    if (version !== detailVersion || selectedOrder.value !== Number(id) || disposed) return
    detail.value = response.data
  } catch (error) {
    if (version === detailVersion) { detail.value = null; detailError.value = errorMessage(error, '详情加载失败，请重试') }
  } finally {
    if (version === detailVersion) detailLoading.value = false
  }
}

async function refreshAll() {
  await Promise.all([loadOrders(), loadDetail()])
}

function chooseAction(action) {
  actionError.value = ''
  if (action === 'claim') { void runAction(action, ''); return }
  activeAction.value = action
}

async function submitAction() {
  if (!canSubmit.value || submitting.value) return
  await runAction(activeAction.value, formText.value.trim())
}

async function runAction(action, text) {
  if (submitting.value) return
  const id = selectedOrder.value
  submitting.value = true; actionError.value = ''
  try {
    const calls = { claim: () => claimWorkOrder(id), reply: () => replyWorkOrder(id, { content: text }), escalate: () => escalateWorkOrder(id, { note: text }), reject: () => rejectWorkOrder(id, { reason: text }), close: () => closeWorkOrder(id, { note: text }) }
    await calls[action]()
    if (drafts[id]) drafts[id][action] = ''
    if (selectedOrder.value === id) activeAction.value = ''
    ElMessage.success('操作已完成')
    await refreshAll()
  } catch (error) {
    actionError.value = errorMessage(error, '提交失败，输入内容已保留，请重试。')
    await loadDetail()
  } finally { submitting.value = false }
}

async function logout() {
  logoutLoading.value = true
  try { await userStore.logoutAction(); await router.replace('/login') }
  finally { logoutLoading.value = false }
}

function voiceStatusText(status) {
  if (status === 'UNCONFIGURED') return '转文字暂不可用，可听原音'
  if (status === 'FAILED') return '转文字失败，可听原音'
  return '尚未转文字'
}

function canTranscribe(attachment) {
  const status = attachment.voiceTranscript?.status
  return !detail.value?.requiresOfflineEmergency && attachment.attachmentType === 'AUDIO' && status !== 'SUCCESS' && status !== 'UNCONFIGURED'
}

function transcriptActionText(status) {
  return status === 'FAILED' ? '重试转文字' : '转文字'
}

async function transcribeAttachment(attachmentId) {
  if (!selectedOrder.value || transcribingId.value) return
  transcribingId.value = attachmentId
  try {
    await transcribeWorkOrderAttachment(selectedOrder.value, attachmentId)
    ElMessage.success('转写已完成')
    await loadDetail()
  } catch (error) {
    ElMessage.error(error?.message || '转文字失败，可听原音')
  } finally {
    transcribingId.value = null
  }
}

function handleNotification(event) {
  if (!event?.detail?.businessType?.startsWith('HELP_ORDER_') && event?.detail?.businessType !== 'NEW_MEDICATION_REVIEW') return
  const id = Number(event.detail.businessId)
  if (id && !(selectedOrder.value === id && document.visibilityState === 'visible')) unread.set(id, event.detail.businessType)
  notificationHint.value = '有新的工单动态，列表已刷新'
  window.clearTimeout(hintTimer)
  hintTimer = window.setTimeout(() => {
    notificationHint.value = ''
  }, 3000)
  void loadOrders()
  if (selectedOrder.value && Number(event.detail.businessId) === Number(selectedOrder.value)) {
    void loadDetail()
  }
}

async function syncNativeState() {
  if (!isNative) return
  const state = await pharmacistNative.getState()
  connection.value = state.status
  notificationsEnabled.value = state.notificationsEnabled
  soundEnabled.value = state.soundEnabled
  await pharmacistNative.setVisibleOrder({ orderId: selectedOrder.value || 0 })
}

function keepListener(promise) {
  promise.then((listener) => { if (disposed) listener.remove(); else listeners.push(listener) })
}

watch(selectedOrder, (id) => {
  detailVersion++; detail.value = null; detailError.value = ''; activeAction.value = ''; actionError.value = ''; specialPending.value = true
  if (id) { unread.delete(id); void loadDetail(id) }
  if (isNative) void pharmacistNative.setVisibleOrder({ orderId: id || 0 })
}, { immediate: true })

onMounted(() => {
  void loadOrders()
  window.addEventListener(ADMIN_NOTIFICATION_EVENT, handleNotification)
  if (isNative) {
    void syncNativeState()
    keepListener(pharmacistNative.addListener('connection', ({ status }) => { connection.value = status }))
    keepListener(CapacitorApp.addListener('appStateChange', ({ isActive }) => {
      if (isActive) { void refreshAll(); void syncNativeState() }
    }))
    keepListener(CapacitorApp.addListener('backButton', () => {
      if (selectedOrder.value) router.push('/mobile/workorders')
      else CapacitorApp.minimizeApp()
    }))
  }
})

onBeforeUnmount(() => {
  window.removeEventListener(ADMIN_NOTIFICATION_EVENT, handleNotification)
  disposed = true; window.clearTimeout(hintTimer)
  listeners.forEach((listener) => listener.remove())
  if (isNative) void pharmacistNative.setVisibleOrder({ orderId: 0 })
})
</script>

<style lang="scss" scoped>
.mobile-workorders {
  min-height: 100vh;
  background: var(--pro-bg-secondary);
  color: var(--pro-text-primary);
  padding: max(16px, env(safe-area-inset-top)) 16px max(24px, env(safe-area-inset-bottom));
  max-width: 760px;
  margin: 0 auto;
}

.header-actions, .action-buttons, .action-footer { display: flex; gap: 8px; flex-wrap: wrap; }
.connection-status { font-size: 13px; color: var(--pro-success); margin: 0 0 14px; }
.connection-status--offline { color: var(--pro-warning); }
.status-filters { display: grid; grid-template-columns: repeat(3, 1fr); gap: 6px; margin: 16px 0; padding: 5px; background: var(--pro-bg-primary); border: 1px solid var(--pro-border-color); border-radius: var(--pro-radius-md); }
.status-filters button { border: 0; border-radius: var(--pro-radius-sm); padding: 12px 4px; background: transparent; color: var(--pro-text-secondary); font: inherit; cursor: pointer; }
.status-filters button.active { background: var(--pro-brand-secondary); color: var(--pro-brand-primary); font-weight: 600; }
.unread-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; background: var(--pro-brand-primary); margin: 0 4px; vertical-align: middle; }
.patient-context, .mobile-actions { background: var(--pro-bg-primary); border: 1px solid var(--pro-border-color); border-radius: var(--pro-radius-md); padding: 14px; min-width: 0; }
.patient-context summary { cursor: pointer; font-weight: 600; padding: 5px 0; }
.patient-fields { display: grid; gap: 12px; font-size: 14px; }
.patient-fields div { display: grid; grid-template-columns: 70px minmax(0, 1fr); gap: 8px; }
.patient-fields dt, .muted { color: var(--pro-text-secondary); }
.patient-fields dd { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.patient-context h4 { margin: 20px 0 10px; }
.medication-row { display: grid; gap: 6px; padding: 10px 0; border-top: 1px solid var(--pro-border-color); font-size: 14px; overflow-wrap: anywhere; }
.medication-row span, .medication-row p { color: var(--pro-text-secondary); margin: 0; white-space: pre-wrap; }
.action-buttons :deep(.el-button) { margin: 0; min-height: 44px; }
.action-footer { margin-top: 12px; justify-content: flex-end; }
.action-error { color: var(--pro-danger); font-size: 14px; }
.mobile-actions form h4 { margin: 18px 0 10px; }
.mobile-workorders :deep(.el-alert) { margin-bottom: 12px; }
.mobile-workorders :deep(.el-dialog__body) { overflow-wrap: anywhere; }
.order-card .el-tag, .detail-summary .el-tag { flex-shrink: 0; }
.order-card strong, .detail-summary h2 { min-width: 0; }
.timeline-item { min-width: 0; overflow-wrap: anywhere; }
.attachment-grid :deep(.el-image) { width: 100%; aspect-ratio: 1; border-radius: var(--pro-radius-sm); }
.mobile-workorders :deep(.srm-item) { flex-wrap: wrap; }
.mobile-workorders :deep(.srm-item__actions) { display: flex; flex-wrap: wrap; gap: 8px; }
.mobile-workorders :deep(.srm-item__actions .el-button) { margin: 0; min-height: 40px; }

.mobile-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.mobile-header p,
.mobile-header h1 {
  margin: 0;
}

.mobile-header p {
  color: var(--pro-text-secondary);
  font-size: 13px;
}

.mobile-header h1 {
  margin-top: 4px;
  font-size: 22px;
}

.notification-hint {
  margin-bottom: 12px;
  padding: 10px 12px;
  border-radius: var(--pro-radius-md);
  background: var(--pro-brand-secondary);
  color: var(--pro-brand-primary);
  font-size: 14px;
}

.order-list,
.order-detail,
.timeline {
  display: grid;
  gap: 12px;
}

.order-card {
  width: 100%;
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-md);
  background: var(--pro-bg-primary);
  padding: 14px;
  text-align: left;
  box-shadow: var(--pro-shadow-sm);
}

.order-card__top,
.detail-summary__top,
.timeline-item__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.order-card strong,
.detail-summary h2 {
  overflow-wrap: anywhere;
}

.order-card p,
.order-card span,
.detail-meta,
.timeline-operator,
.timeline-item__head span {
  color: var(--pro-text-secondary);
  font-size: 13px;
}

.detail-summary,
.timeline {
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-md);
  background: var(--pro-bg-primary);
  padding: 14px;
}

.back-button {
  justify-self: start;
}

.detail-summary h2,
.timeline h3 {
  margin: 0;
}

.detail-description,
.timeline-content {
  white-space: pre-wrap;
  line-height: 1.6;
}

.timeline-item {
  display: grid;
  gap: 6px;
  padding-top: 12px;
  border-top: 1px solid var(--pro-border-color);
}

.attachment-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.audio-attachment {
  grid-column: 1 / -1;
  display: grid;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--pro-radius-sm);
  background: var(--pro-bg-secondary);
}

.audio-attachment__player {
  display: flex;
  align-items: center;
  gap: 8px;
}

.audio-attachment__player audio {
  width: min(260px, 100%);
  height: 36px;
}

.audio-attachment p {
  margin: 0;
  color: var(--pro-text-primary);
  font-size: 13px;
  line-height: 1.5;
}

.audio-attachment__muted {
  color: var(--pro-text-secondary) !important;
}

</style>
