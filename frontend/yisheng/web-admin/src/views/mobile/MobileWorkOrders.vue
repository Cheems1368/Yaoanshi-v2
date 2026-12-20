<template>
  <main class="mobile-workorders">
    <header class="mobile-header">
      <div>
        <p>医生移动工单</p>
        <h1>{{ selectedOrder ? '工单详情' : '升级待办' }}</h1>
      </div>
      <el-button circle :icon="Refresh" :loading="loading" @click="loadOrders" />
    </header>

    <div v-if="notificationHint" class="notification-hint">{{ notificationHint }}</div>

    <section v-if="!selectedOrder" class="order-list">
      <el-skeleton v-if="loading" :rows="6" animated />
      <el-empty v-else-if="orders.length === 0" description="暂无升级工单" />
      <button
        v-for="order in orders"
        v-else
        :key="order.id"
        class="order-card"
        type="button"
        @click="selectOrder(order.id)"
      >
        <div class="order-card__top">
          <strong>{{ order.title }}</strong>
          <el-tag :type="statusTagType(order.status)" size="small">{{ statusText(order.status, 'doctor', order.requiresOfflineEmergency) }}</el-tag>
        </div>
        <p>{{ order.description || order.title }}</p>
        <OrderServiceInfo :order="order" role="doctor" compact />
        <span>{{ order.patientName }} · {{ categoryText(order.category) }} · {{ formatDate(order.createdAt) }}</span>
      </button>
    </section>

    <section v-else class="order-detail">
      <el-button text :icon="ArrowLeft" class="back-button" @click="selectedOrder = null">返回列表</el-button>

      <el-skeleton v-if="detailLoading" :rows="8" animated />
      <template v-else-if="detail?.id === selectedOrder">
        <article class="detail-summary">
          <div class="detail-summary__top">
            <h2>{{ detail.title }}</h2>
            <el-tag :type="statusTagType(detail.status)">{{ statusText(detail.status, 'doctor', detail.requiresOfflineEmergency) }}</el-tag>
          </div>
          <p class="detail-meta">{{ categoryText(detail.category) }} · {{ formatDate(detail.createdAt) }}</p>
          <p v-if="detail.description" class="detail-description">{{ detail.description }}</p>
          <OrderServiceInfo :order="detail" role="doctor" />
        </article>

        <article v-if="detail.patientContext" class="patient-context">
          <h3>患者上下文</h3>
          <dl>
            <div>
              <dt>患者</dt>
              <dd>{{ contextName }}</dd>
            </div>
            <div>
              <dt>主要诊断</dt>
              <dd>{{ detail.patientContext.primaryDiseaseName || '未填写' }}</dd>
            </div>
            <div>
              <dt>药物过敏</dt>
              <dd>{{ detail.patientContext.drugAllergy || '未填写' }}</dd>
            </div>
            <div>
              <dt>食物过敏</dt>
              <dd>{{ detail.patientContext.foodAllergy || '未填写' }}</dd>
            </div>
            <div>
              <dt>当前用药</dt>
              <dd>{{ detail.patientContext.currentMedicationSummary || '未填写' }}</dd>
            </div>
            <div>
              <dt>病史摘要</dt>
              <dd>{{ detail.patientContext.medicalHistorySummary || '未填写' }}</dd>
            </div>
          </dl>
        </article>

        <article class="timeline">
          <h3>会话记录</h3>
          <div v-for="event in detail.events || []" :key="event.id" class="timeline-item">
            <div class="timeline-item__head">
              <strong>{{ eventText(event.eventType) }}</strong>
              <span>{{ formatDate(event.eventAt) }}</span>
            </div>
            <p class="timeline-operator">{{ event.operatorName || event.operatorType }}</p>
            <el-tag v-if="event.decisionResult" type="success" size="small" effect="plain">
              {{ decisionText(event.decisionResult) }}
            </el-tag>
            <p v-if="event.content" class="timeline-content">{{ event.content }}</p>
            <div v-if="event.attachments?.length" class="attachment-grid">
              <template v-for="attachment in event.attachments" :key="attachment.fileAssetId">
                <a
                  v-if="attachment.attachmentType !== 'AUDIO' && attachmentMedia.get(attachment.downloadUrl)?.url"
                  :href="attachmentMedia.get(attachment.downloadUrl)?.url"
                  target="_blank"
                  rel="noreferrer"
                >
                  <img :src="attachmentMedia.get(attachment.downloadUrl)?.url" :alt="attachment.originalFilename" />
                </a>
                <div v-else-if="attachment.attachmentType === 'AUDIO'" class="audio-attachment">
                  <div class="audio-attachment__player">
                    <audio v-if="attachmentMedia.get(attachment.downloadUrl)?.url" :src="attachmentMedia.get(attachment.downloadUrl)?.url" controls preload="metadata" />
                    <span>{{ attachment.durationSeconds || 1 }}″</span>
                  </div>
                  <p v-if="attachment.voiceTranscript?.text">转写：{{ attachment.voiceTranscript.text }}</p>
                  <p v-else class="audio-attachment__muted">{{ voiceStatusText(attachment.voiceTranscript?.status) }}</p>
                </div>
                <span v-if="attachmentMedia.get(attachment.downloadUrl)?.failed">附件暂不可用</span>
              </template>
            </div>
          </div>
        </article>

        <footer v-if="canDecide" class="decision-box">
          <el-segmented v-model="decisionResult" :options="decisionOptions" block />
          <el-input
            v-model="decisionContent"
            type="textarea"
            :rows="4"
            resize="none"
            placeholder="填写医生最终结论，患者和药师都会看到"
          />
          <el-button
            type="primary"
            :loading="deciding"
            :disabled="!decisionContent.trim()"
            @click="submitDecision"
          >
            提交医生决策
          </el-button>
        </footer>
        <div v-else class="terminal-note">
          {{ terminalText }}
          <el-input
            v-if="decisionContent.trim()"
            :model-value="decisionContent"
            aria-label="未提交的医生决策"
            type="textarea"
            :rows="3"
            readonly
          />
        </div>
      </template>
    </section>
  </main>
</template>

<script setup>
import { useAttachmentMedia } from '@/utils/attachmentMedia'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ArrowLeft, Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { doctorDecisionWorkOrder, getWorkOrderDetail, getWorkOrders } from '@/api/workorders'
import { ADMIN_NOTIFICATION_EVENT } from '@/utils/adminNotifications'
import OrderServiceInfo from '@/views/workorders/components/OrderServiceInfo.vue'
import {
  categoryText,
  decisionText,
  eventText,
  formatDate,
  statusTagType,
  statusText
} from '@/views/workorders/composables/useWorkOrders'

const orders = ref([])
const loading = ref(false)
const selectedOrder = ref(null)
const detail = ref(null)
let detailVersion = 0
const attachmentMedia = useAttachmentMedia(() => detail.value?.id === selectedOrder.value
  ? (detail.value.events || []).flatMap(event => event.attachments || []) : [])
const detailLoading = ref(false)
const decisionResult = ref('ADOPTED')
const decisionContent = ref('')
const deciding = ref(false)
const notificationHint = ref('')

const decisionOptions = [
  { label: '采纳建议', value: 'ADOPTED' },
  { label: '不采纳建议', value: 'NOT_ADOPTED' }
]

const canDecide = computed(() => !detail.value?.requiresOfflineEmergency && ['WAITING_DOCTOR', 'DOCTOR_IN_PROGRESS'].includes(detail.value?.status))
const terminalText = computed(() => {
  if (detail.value?.requiresOfflineEmergency) return '紧急留档仅供查看。'
  if (detail.value?.status === 'CLOSED') return '工单已关闭，当前仅支持查看。'
  if (detail.value?.status === 'REJECTED') return '工单已驳回，当前仅支持查看。'
  return '当前状态不能提交医生决策。'
})
const contextName = computed(() => {
  const context = detail.value?.patientContext || {}
  const parts = [context.name, context.gender, context.age ? `${context.age}岁` : null].filter(Boolean)
  return parts.join(' / ') || '未填写'
})

function voiceStatusText(status) {
  if (status === 'UNCONFIGURED') return '转文字暂不可用，可听原音'
  if (status === 'FAILED') return '转文字失败，可听原音'
  return '尚未转文字'
}

async function loadOrders() {
  loading.value = true
  try {
    const response = await getWorkOrders({ status: 'WAITING_DOCTOR,DOCTOR_IN_PROGRESS', pageNo: 1, pageSize: 30 })
    orders.value = response.data?.list || []
  } finally {
    loading.value = false
  }
}

async function selectOrder(id) {
  if (selectedOrder.value !== id) {
    detail.value = null
    decisionContent.value = ''
    decisionResult.value = 'ADOPTED'
  }
  selectedOrder.value = id
  await loadDetail(id)
}

async function loadDetail(id = selectedOrder.value) {
  if (!id || selectedOrder.value !== id) return
  const version = ++detailVersion
  const current = () => version === detailVersion && selectedOrder.value === id
  detailLoading.value = true
  try {
    const response = await getWorkOrderDetail(id)
    if (current()) detail.value = response.data
  } catch {
    if (current()) detail.value = null
  } finally {
    if (current()) detailLoading.value = false
  }
}

async function submitDecision() {
  if (!selectedOrder.value || !canDecide.value || !decisionContent.value.trim()) return
  const id = selectedOrder.value
  deciding.value = true
  try {
    await doctorDecisionWorkOrder(id, {
      decisionResult: decisionResult.value,
      content: decisionContent.value.trim()
    })
    if (selectedOrder.value === id) {
      decisionContent.value = ''
      decisionResult.value = 'ADOPTED'
    }
    ElMessage.success('医生决策已提交')
    await Promise.allSettled([loadOrders(), loadDetail(id)])
  } catch (error) {
    if ([40011, 40037].includes(error.code)) await Promise.allSettled([loadOrders(), loadDetail(id)])
  } finally {
    deciding.value = false
  }
}

function handleNotification(event) {
  if (!event?.detail?.businessType?.startsWith('HELP_ORDER_')) return
  notificationHint.value = '有新的工单动态，列表已刷新'
  window.setTimeout(() => {
    notificationHint.value = ''
  }, 3000)
  void loadOrders()
  if (selectedOrder.value && Number(event.detail.businessId) === Number(selectedOrder.value)) {
    void loadDetail()
  }
}

onMounted(() => {
  void loadOrders()
  window.addEventListener(ADMIN_NOTIFICATION_EVENT, handleNotification)
})

onBeforeUnmount(() => {
  window.removeEventListener(ADMIN_NOTIFICATION_EVENT, handleNotification)
})
</script>

<style lang="scss" scoped>
.mobile-workorders {
  min-height: 100vh;
  background: var(--pro-bg-secondary);
  color: var(--pro-text-primary);
  padding: 16px;
}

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
.timeline,
.patient-context {
  display: grid;
  gap: 12px;
}

.order-card,
.detail-summary,
.patient-context,
.timeline,
.decision-box,
.terminal-note {
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-md);
  background: var(--pro-bg-primary);
}

.order-card {
  width: 100%;
  padding: 14px;
  text-align: left;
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
  margin: 0;
  color: var(--pro-text-primary);
}

.order-card p,
.detail-description,
.timeline-content {
  margin: 8px 0 0;
  color: var(--pro-text-primary);
  line-height: 1.55;
  white-space: pre-wrap;
}

.order-card span,
.detail-meta,
.timeline-item__head span,
.timeline-operator {
  color: var(--pro-text-secondary);
  font-size: 13px;
}

.back-button {
  justify-self: start;
}

.detail-summary,
.patient-context,
.timeline,
.decision-box,
.terminal-note {
  padding: 14px;
}

.patient-context h3,
.timeline h3 {
  margin: 0;
  font-size: 16px;
}

.patient-context dl {
  display: grid;
  gap: 10px;
  margin: 0;
}

.patient-context dt {
  margin-bottom: 2px;
  color: var(--pro-text-secondary);
  font-size: 12px;
}

.patient-context dd {
  margin: 0;
  color: var(--pro-text-primary);
  line-height: 1.45;
}

.timeline-item {
  display: grid;
  gap: 6px;
  padding: 12px 0;
  border-top: 1px solid var(--pro-border-color);
}

.timeline-item:first-of-type {
  border-top: none;
}

.timeline-content {
  padding: 10px 12px;
  border-radius: var(--pro-radius-sm);
  background: var(--pro-bg-secondary);
}

.attachment-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.attachment-grid a {
  display: block;
  aspect-ratio: 1;
  overflow: hidden;
  border-radius: var(--pro-radius-sm);
  border: 1px solid var(--pro-border-color);
}

.attachment-grid img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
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

.decision-box {
  display: grid;
  gap: 12px;
  box-shadow: var(--pro-shadow-sm);
}

.terminal-note {
  color: var(--pro-text-secondary);
  text-align: center;
}
</style>
