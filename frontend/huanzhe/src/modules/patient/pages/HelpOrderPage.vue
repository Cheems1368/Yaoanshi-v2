<template>
  <ion-page>
    <ion-header>
      <ion-toolbar>
        <ion-title>用药求助</ion-title>
      </ion-toolbar>
    </ion-header>

    <ion-content class="page-content">
      <ion-refresher slot="fixed" @ionRefresh="handleRefresh($event)">
        <ion-refresher-content></ion-refresher-content>
      </ion-refresher>
      <div class="page-container">
        <ion-card class="form-card">
          <ion-card-header>
            <ion-card-title>提交求助工单</ion-card-title>
          </ion-card-header>
          <ion-card-content>
            <ion-item lines="none">
              <ion-checkbox v-model="form.requiresOfflineEmergency" :disabled="submitting || recording || voiceBusy">
                需要紧急求助
              </ion-checkbox>
            </ion-item>
            <OfflineEmergencyNotice v-if="form.requiresOfflineEmergency" :message="emergencyMessage" />
            <p v-else class="service-window" role="status">
              {{ serviceWindow?.notice || '服务时间为北京时间周一至周五 08:30–17:30。' }}
              <template v-if="serviceWindow?.nextOpensAt">
                下次服务于 {{ formatHelpOrderTime(serviceWindow.nextOpensAt) }} 开始。
              </template>
            </p>

            <ion-item>
              <ion-label position="stacked">问题类型</ion-label>
              <ion-select v-model="form.category" interface="popover">
                <ion-select-option value="MEDICATION_CONSULTATION">用药咨询</ion-select-option>
                <ion-select-option value="MISSED_OR_WRONG_DOSE">漏服 / 错服</ion-select-option>
                <ion-select-option value="ADVERSE_REACTION">不良反应</ion-select-option>
                <ion-select-option value="PLAN_CHANGE">计划调整</ion-select-option>
                <ion-select-option value="OTHER">其他</ion-select-option>
              </ion-select>
            </ion-item>

            <ion-item>
              <ion-label position="stacked">标题</ion-label>
              <ion-input v-model="form.title" placeholder="例如：今天上午漏服降压药怎么办" />
            </ion-item>

            <ion-item>
              <ion-label position="stacked">详细说明</ion-label>
              <ion-textarea
                v-model="form.description"
                auto-grow
                placeholder="可选填写：当前症状、药名、时间点以及希望获得的帮助"
              />
            </ion-item>

            <div class="image-uploader">
              <div class="privacy-warning">上传前请确认图片中不要拍入姓名、身份证、病历号等敏感信息。</div>
              <div class="image-actions">
                <ion-button fill="outline" size="small" :disabled="selectedImages.length >= 3" @click="openCameraInput">
                  拍照
                </ion-button>
                <ion-button fill="outline" size="small" :disabled="selectedImages.length >= 3" @click="openGalleryInput">
                  选择图片
                </ion-button>
                <span class="image-count">{{ selectedImages.length }}/3</span>
              </div>
              <input
                ref="cameraInput"
                class="file-input"
                type="file"
                accept="image/jpeg,image/png,image/webp"
                capture="environment"
                @change="handleImageInput"
              />
              <input
                ref="galleryInput"
                class="file-input"
                type="file"
                accept="image/jpeg,image/png,image/webp"
                multiple
                @change="handleImageInput"
              />
              <div v-if="selectedImages.length" class="image-preview-list">
                <div v-for="image in selectedImages" :key="image.id" class="image-preview">
                  <img :src="image.previewUrl" :alt="image.file.name" />
                  <button type="button" class="image-remove" :disabled="submitting" @click="removeImage(image.id)">移除</button>
                </div>
              </div>
            </div>

            <div class="voice-uploader">
              <button
                type="button"
                class="voice-hold-button"
                :class="{ 'voice-hold-button--recording': recording }"
                :disabled="submitting || voiceBusy || !canSubmit"
                @pointerdown.prevent="startVoice"
                @pointerup.prevent="finishVoice"
                @pointercancel.prevent="cancelVoice"
                @contextmenu.prevent
              >
                {{ recording ? (form.requiresOfflineEmergency ? '松开后提交语音留档' : '松开发送语音') : voiceBusy ? '语音提交中...' : '按住说话' }}
              </button>
              <div class="voice-hint">
                {{ form.requiresOfflineEmergency ? '图片和语音均为可选材料。请先求助线下急救。' : '语音最长 60 秒，发送后可在详情中点击“转文字”。' }}
              </div>
            </div>

            <ion-button expand="block" :disabled="submitting || recording || !canSubmit" @click="submitOrder">
              {{ submitting ? '提交中...' : form.requiresOfflineEmergency ? '自愿提交留档' : '提交工单' }}
            </ion-button>
          </ion-card-content>
        </ion-card>

        <ion-card class="list-card">
          <ion-card-header>
            <ion-card-title>我的工单</ion-card-title>
          </ion-card-header>
          <ion-card-content>
            <div v-if="loading" class="loading-state">
              <ion-spinner name="crescent" />
            </div>

            <EmptyState v-else-if="orders.length === 0" type="no-orders" />

            <div v-else class="order-list">
              <button
                v-for="order in orders"
                :key="order.id"
                class="order-item"
                type="button"
                @click="openDetail(order.id)"
              >
                <div class="order-top">
                  <div>
                    <div class="order-title">{{ order.title }}</div>
                    <div class="order-meta">{{ categoryText(order.category) }} · {{ formatDateTime(order.createdAt) }}</div>
                  </div>
                  <ion-badge :color="statusColor(order.status)">{{ statusText(order.status) }}</ion-badge>
                </div>
                <p class="order-desc">{{ order.description || order.title }}</p>
                <div v-if="order.requiresOfflineEmergency" class="emergency-list-label">线下急救留档 · 请立即拨打 120，勿等待线上回复</div>
                <div v-else class="order-meta">
                  当前处理：{{ order.currentHandlerName || handlerText(order.currentHandlerType) || '待分配' }}
                </div>
                <div v-if="order.rejectReason" class="order-meta">驳回原因：{{ order.rejectReason }}</div>
                <div v-if="!order.requiresOfflineEmergency && order.serviceNotice" class="order-meta">{{ order.serviceNotice }}</div>
                <div v-if="order.doctorResponseDueAt && !order.doctorFirstRespondedAt && !['CLOSED', 'REJECTED'].includes(order.status)" class="order-meta">
                  医生首响截止 {{ formatHelpOrderTime(order.doctorResponseDueAt) }}（北京时间）
                </div>
                <div v-else-if="order.pharmacistResponseDueAt && !order.pharmacistFirstRespondedAt && !['CLOSED', 'REJECTED'].includes(order.status)" class="order-meta">
                  药师首响截止 {{ formatHelpOrderTime(order.pharmacistResponseDueAt) }}（北京时间）
                </div>
              </button>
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
  IonBadge,
  IonButton,
  IonCard,
  IonCardContent,
  IonCardHeader,
  IonCardTitle,
  IonCheckbox,
  IonContent,
  IonHeader,
  IonInput,
  IonItem,
  IonLabel,
  IonPage,
  IonRefresher,
  IonRefresherContent,
  IonSelect,
  IonSelectOption,
  IonSpinner,
  IonTextarea,
  IonTitle,
  IonToast,
  IonToolbar,
  onIonViewDidLeave,
  onIonViewWillEnter
} from '@ionic/vue'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { helpOrderService, type HelpOrderDTO, type HelpOrderServiceWindow } from '@/modules/patient/api/mvp'
import OfflineEmergencyNotice from '@/modules/patient/components/OfflineEmergencyNotice.vue'
import { cancelVoiceRecording, startVoiceRecording, stopVoiceRecording } from '@/modules/patient/composables/useVoiceRecorder'
import { uploadHelpOrderVoice } from '@/modules/patient/composables/useHelpOrderVoiceUpload'
import { formatHelpOrderTime } from '@/modules/patient/utils/helpOrderTime'

const route = useRoute()
const router = useRouter()
const loading = ref(false)
const submitting = ref(false)
const orders = ref<HelpOrderDTO[]>([])
const showToast = ref(false)
const toastMessage = ref('')
const recording = ref(false)
const voiceBusy = ref(false)
const cameraInput = ref<HTMLInputElement | null>(null)
const galleryInput = ref<HTMLInputElement | null>(null)
const selectedImages = ref<SelectedImage[]>([])
const serviceWindow = ref<HelpOrderServiceWindow | null>(null)
const online = ref(navigator.onLine)
const emergencyStatus = ref('')
let windowRefresh: number | undefined
let windowRequest = 0
let formVisible = false

const allowedImageTypes = new Set(['image/jpeg', 'image/png', 'image/webp'])
const maxImageSizeBytes = 10 * 1024 * 1024

interface SelectedImage {
  id: string
  file: File
  previewUrl: string
}

const form = ref({
  category: 'MEDICATION_CONSULTATION',
  title: '',
  description: '',
  requiresOfflineEmergency: false
})

const canSubmit = computed(() => Boolean(form.value.title.trim()))
const emergencyMessage = computed(() => {
  if (!online.value) return '当前网络不可用。请先线下求助，恢复网络后可自愿提交留档。'
  if (submitting.value) return '正在提交留档。请先线下求助，勿等待上传或提交完成。'
  return emergencyStatus.value || '可自愿提交留档，是否提交不影响线下求助。'
})

const loadServiceWindow = async () => {
  window.clearTimeout(windowRefresh)
  const request = ++windowRequest
  if (!formVisible || !navigator.onLine) return
  try {
    const response = await helpOrderService.getServiceWindow()
    if (request !== windowRequest) return
    serviceWindow.value = response.data ?? null
    const delay = serviceWindow.value?.untilChangeMillis
    if (typeof delay === 'number' && delay >= 0) {
      windowRefresh = window.setTimeout(loadServiceWindow, Math.max(1000, delay))
    }
  } catch {
    if (request === windowRequest) serviceWindow.value = null
  }
}

const updateConnectivity = () => {
  online.value = navigator.onLine
  if (!online.value) serviceWindow.value = null
  void loadServiceWindow()
}

const refreshWindowWhenVisible = () => {
  if (document.visibilityState === 'visible') updateConnectivity()
}

const showMessage = (message: string) => {
  toastMessage.value = message
  showToast.value = true
}

const reportSubmissionFailure = (message: string) => {
  if (form.value.requiresOfflineEmergency) {
    emergencyStatus.value = '未能确认留档结果。请先寻求线下急救，稍后可查看工单。'
  }
  showMessage(message)
}

const readQueryValue = (value: unknown) => {
  if (Array.isArray(value)) {
    return typeof value[0] === 'string' ? value[0] : ''
  }
  return typeof value === 'string' ? value : ''
}

const applyPrefillFromQuery = async () => {
  const category = readQueryValue(route.query.category)
  const title = readQueryValue(route.query.title)
  const description = readQueryValue(route.query.description)
  const requiresOfflineEmergency = readQueryValue(route.query.requiresOfflineEmergency)

  if (!category && !title && !description && !requiresOfflineEmergency) {
    return
  }

  form.value = {
    category: category || 'MEDICATION_CONSULTATION',
    title,
    description,
    requiresOfflineEmergency: requiresOfflineEmergency === 'true'
  }

  await router.replace({ path: route.path, query: {} })
}

const loadOrders = async () => {
  loading.value = true
  try {
    const response = await helpOrderService.getHelpOrders({ pageNo: 1, pageSize: 20 })
    orders.value = response.data?.list ?? []
  } catch (error: any) {
    orders.value = []
    showMessage(error?.message || '工单列表加载失败')
  } finally {
    loading.value = false
  }
}

const resetForm = () => {
  form.value = {
    category: 'MEDICATION_CONSULTATION',
    title: '',
    description: '',
    requiresOfflineEmergency: false
  }
  clearImages()
  emergencyStatus.value = ''
}

const openDetail = (id: number) => {
  void router.push(`/help-order/${id}`)
}

const createOrder = async (extraPayload: Record<string, unknown> = {}) => {
  const attachmentFileAssetIds = await uploadSelectedImages()
  const response = await helpOrderService.createHelpOrder({
    category: form.value.category,
    title: form.value.title.trim(),
    description: form.value.description.trim() || undefined,
    requiresOfflineEmergency: form.value.requiresOfflineEmergency,
    attachmentFileAssetIds,
    ...extraPayload
  })
  const createdId = response.data?.id
  if (createdId) {
    await router.push({
      path: `/help-order/${createdId}`,
      state: { emergencyHelpRecord: form.value.requiresOfflineEmergency }
    })
    resetForm()
    return
  }
  if (form.value.requiresOfflineEmergency) {
    emergencyStatus.value = '留档已提交。请继续线下求助。'
    showMessage('留档已提交')
  } else {
    resetForm()
    showMessage('工单已提交')
  }
  await loadOrders()
}

const submitOrder = async () => {
  if (submitting.value || recording.value) return
  if (!canSubmit.value) {
    showMessage('请填写标题')
    return
  }

  submitting.value = true
  try {
    await createOrder()
  } catch (error: any) {
    reportSubmissionFailure(error?.message || '提交失败')
  } finally {
    submitting.value = false
  }
}

const startVoice = async () => {
  if (submitting.value || voiceBusy.value) return
  if (!canSubmit.value) {
    showMessage('请先填写标题')
    return
  }
  try {
    await startVoiceRecording(() => {
      void finishVoice()
    })
    recording.value = true
  } catch (error: any) {
    reportSubmissionFailure(error?.message === 'VOICE_RECORDER_UNSUPPORTED' ? '当前环境不支持录音' : '无法启动麦克风')
  }
}

const finishVoice = async () => {
  if (!recording.value || voiceBusy.value) return
  recording.value = false
  voiceBusy.value = true
  submitting.value = true
  try {
    const recordingResult = await stopVoiceRecording()
    const voiceAttachment = await uploadHelpOrderVoice(recordingResult)
    await createOrder({ voiceAttachment })
  } catch (error: any) {
    reportSubmissionFailure(error?.message || '语音发送失败')
  } finally {
    voiceBusy.value = false
    submitting.value = false
  }
}

const cancelVoice = () => {
  if (!recording.value) return
  recording.value = false
  cancelVoiceRecording()
  showMessage('已取消语音')
}

const openCameraInput = () => {
  cameraInput.value?.click()
}

const openGalleryInput = () => {
  galleryInput.value?.click()
}

const handleImageInput = (event: Event) => {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (!files.length) return

  for (const file of files) {
    if (selectedImages.value.length >= 3) {
      showMessage('单条消息最多上传 3 张图片')
      break
    }
    if (!allowedImageTypes.has(file.type)) {
      showMessage('仅支持 JPG、PNG、WebP 图片')
      continue
    }
    if (file.size > maxImageSizeBytes) {
      showMessage('单张图片不能超过 10MB')
      continue
    }
    selectedImages.value.push({
      id: `${Date.now()}-${Math.random().toString(16).slice(2)}`,
      file,
      previewUrl: URL.createObjectURL(file)
    })
  }
}

const removeImage = (id: string) => {
  const image = selectedImages.value.find((item) => item.id === id)
  if (image) {
    URL.revokeObjectURL(image.previewUrl)
  }
  selectedImages.value = selectedImages.value.filter((item) => item.id !== id)
}

const clearImages = () => {
  selectedImages.value.forEach((image) => URL.revokeObjectURL(image.previewUrl))
  selectedImages.value = []
}

const uploadSelectedImages = async () => {
  const ids: number[] = []
  for (const image of selectedImages.value) {
    const contentType = image.file.type
    const presign = await helpOrderService.presignImage({
      filename: image.file.name || 'help-order-image.jpg',
      contentType,
      sizeBytes: image.file.size,
      businessType: 'HELP_ORDER_IMAGE'
    })
    await helpOrderService.uploadToPresignedUrl(presign.data.uploadUrl, image.file, contentType)
    const registered = await helpOrderService.registerImage({
      fileAssetId: presign.data.fileAssetId,
      objectKey: presign.data.objectKey,
      originalFilename: image.file.name || presign.data.filename,
      contentType,
      sizeBytes: image.file.size,
      businessType: 'HELP_ORDER_IMAGE'
    })
    ids.push(registered.data.id)
  }
  return ids
}

const statusText = (status: string) => {
  const map: Record<string, string> = {
    SUBMITTED: '待药师处理',
    PHARMACIST_IN_PROGRESS: '药师处理中',
    WAITING_DOCTOR: '待医生处理',
    DOCTOR_IN_PROGRESS: '医生处理中',
    CLOSED: '已关闭',
    REJECTED: '已驳回'
  }
  return map[status] || status
}

const statusColor = (status: string) => {
  if (status === 'CLOSED') return 'success'
  if (status === 'REJECTED') return 'danger'
  if (status === 'WAITING_DOCTOR' || status === 'DOCTOR_IN_PROGRESS') return 'warning'
  return 'primary'
}

const categoryText = (category: string) => {
  const map: Record<string, string> = {
    MEDICATION_CONSULTATION: '用药咨询',
    MISSED_OR_WRONG_DOSE: '漏服 / 错服',
    ADVERSE_REACTION: '不良反应',
    PLAN_CHANGE: '计划调整',
    OTHER: '其他'
  }
  return map[category] || category
}

const handlerText = (handlerType?: string | null) => {
  if (handlerType === 'PHARMACIST') return '药师'
  if (handlerType === 'DOCTOR') return '医生'
  return ''
}

const formatDateTime = (value?: string | null) => {
  if (!value) return '--'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false })
}

async function handleRefresh(event: CustomEvent) {
  try {
    await Promise.all([loadOrders(), loadServiceWindow()])
  } finally {
    (event.target as HTMLIonRefresherElement).complete()
  }
}

onIonViewWillEnter(async () => {
  formVisible = true
  online.value = navigator.onLine
  window.addEventListener('online', updateConnectivity)
  window.addEventListener('offline', updateConnectivity)
  document.addEventListener('visibilitychange', refreshWindowWhenVisible)
  await applyPrefillFromQuery()
  await Promise.all([loadOrders(), loadServiceWindow()])
})

onIonViewDidLeave(() => {
  formVisible = false
  windowRequest++
  window.clearTimeout(windowRefresh)
  window.removeEventListener('online', updateConnectivity)
  window.removeEventListener('offline', updateConnectivity)
  document.removeEventListener('visibilitychange', refreshWindowWhenVisible)
})
</script>

<style scoped>
.service-window {
  margin-block: 8px 14px;
  color: var(--ion-color-step-650, #525866);
}
.emergency-list-label {
  color: #851d1b;
  font-weight: 700;
}
.page-content {
  --background: var(--patient-bg-page);
}

.page-container {
  padding: var(--patient-space-4);
}

.form-card,
.list-card {
  border-radius: var(--patient-radius-lg);
  box-shadow: var(--patient-shadow-sm);
}

.checkbox-label {
  margin-left: var(--patient-space-3);
}

.image-uploader {
  display: grid;
  gap: var(--patient-space-3);
  margin: var(--patient-space-4) 0;
}

.voice-uploader {
  display: grid;
  gap: var(--patient-space-2);
  margin: var(--patient-space-4) 0;
}

.voice-hold-button {
  width: 100%;
  min-height: 48px;
  border: 0;
  border-radius: var(--patient-radius-lg);
  background: var(--patient-primary);
  color: var(--patient-text-inverse);
  font-size: var(--patient-font-body);
  font-weight: var(--patient-font-semibold);
  touch-action: none;
}

.voice-hold-button--recording {
  background: var(--patient-danger);
}

.voice-hold-button:disabled {
  opacity: 0.58;
}

.voice-hint {
  color: var(--patient-text-secondary);
  font-size: var(--patient-font-helper);
}

.privacy-warning {
  padding: var(--patient-space-3);
  border-radius: var(--patient-radius-md);
  background: rgba(245, 158, 11, 0.12);
  color: var(--patient-warning);
  font-size: var(--patient-font-helper);
  line-height: var(--patient-leading-normal);
}

.image-actions {
  display: flex;
  align-items: center;
  gap: var(--patient-space-2);
  flex-wrap: wrap;
}

.image-count {
  color: var(--patient-text-secondary);
  font-size: var(--patient-font-helper);
}

.file-input {
  display: none;
}

.image-preview-list {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--patient-space-2);
}

.image-preview {
  position: relative;
  aspect-ratio: 1;
  overflow: hidden;
  border-radius: var(--patient-radius-md);
  background: var(--patient-bg-page);
}

.image-preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.image-remove {
  position: absolute;
  right: 4px;
  bottom: 4px;
  border: 0;
  border-radius: var(--patient-radius-sm);
  padding: 4px 6px;
  background: rgba(15, 23, 42, 0.72);
  color: #fff;
  font-size: 12px;
}

.loading-state {
  text-align: center;
  padding: var(--patient-space-8) var(--patient-space-3);
}

.order-list {
  display: grid;
  gap: var(--patient-space-3);
}

.order-item {
  width: 100%;
  padding: var(--patient-space-4);
  border: 0;
  border-radius: var(--patient-radius-md);
  background: var(--patient-bg-page);
  text-align: left;
  min-height: 64px;
}

.order-top {
  display: flex;
  justify-content: space-between;
  gap: var(--patient-space-3);
  align-items: flex-start;
}

.order-top > div {
  flex: 1;
  min-width: 0;
}

.order-top ion-badge {
  flex-shrink: 0;
  line-height: var(--patient-leading-normal);
  white-space: nowrap;
}

.order-title {
  line-height: var(--patient-leading-normal);
  overflow-wrap: anywhere;
  font-size: var(--patient-font-body);
  font-weight: var(--patient-font-bold);
  color: var(--patient-text-primary);
}

.order-meta,
.order-desc {
  color: var(--patient-text-secondary);
  line-height: var(--patient-leading-normal);
  overflow-wrap: anywhere;
}

.order-desc {
  margin: var(--patient-space-2) 0;
  white-space: pre-wrap;
}

</style>
