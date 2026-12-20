<template>
  <section class="page-shell pro-page-shell">
    <header class="page-header pro-page-header">
      <div class="pro-page-header__copy">
        <h2>处方复核</h2>
        <p>集中处理患者上传的处方图片，完成人工录入、DDI 提示确认和最终复核。</p>
      </div>
      <div class="query-bar pro-toolbar">
        <el-input
          v-model="query.keyword"
          clearable
          placeholder="搜索患者姓名 / 院内患者 ID / 处方 ID"
          class="query-input pro-toolbar__grow"
          @keyup.enter="loadPrescriptions"
        />
        <el-select v-model="query.status" clearable placeholder="全部状态" class="query-select">
          <el-option label="待复核" value="UPLOADED" />
          <el-option label="OCR 已预填" value="OCR_DONE" />
          <el-option label="已复核" value="PHARMACIST_CONFIRMED" />
          <el-option label="已驳回" value="REJECTED" />
        </el-select>
        <el-button type="primary" @click="handleSearch">查询</el-button>
      </div>
    </header>

    <el-alert v-if="errorMessage" :closable="false" type="error" :title="errorMessage" show-icon />

    <section class="panel pro-table-panel">
      <div class="table-scroll pro-table-scroll">
        <el-table
          v-loading="loading"
          :data="prescriptions"
          border
          table-layout="auto"
          empty-text="暂无处方待处理"
        >
          <el-table-column prop="id" label="处方 ID" width="120" />
          <el-table-column prop="patientName" label="患者" min-width="160" show-overflow-tooltip />
          <el-table-column label="提交人" min-width="180"><template #default="{ row }">{{ careOperatorText(row.careOperator, row.submittedByType === 'FAMILY' ? '亲情号' : '本人') }}</template></el-table-column>
          <el-table-column prop="hospitalPatientId" label="院内患者 ID" min-width="180" show-overflow-tooltip />
          <el-table-column prop="status" label="状态" width="140">
            <template #default="{ row }">
              <el-tag :type="statusTagType(row.status)" effect="plain">{{ statusText(row.status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="ocrStatus" label="OCR 状态" min-width="200">
            <template #default="{ row }">
              <span class="pro-ellipsis">{{ ocrStatusText(row.ocrStatus) }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="提交时间" min-width="180">
            <template #default="{ row }">
              {{ formatDate(row.createdAt) }}
            </template>
          </el-table-column>
          <el-table-column label="操作" width="120" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row.id)">{{ isPendingReview(row.status) ? '进入复核' : '查看详情' }}</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div class="pagination-row pro-pagination-row">
        <el-pagination
          background
          layout="total, prev, pager, next"
          :current-page="query.pageNo"
          :page-size="query.pageSize"
          :total="total"
          @current-change="handlePageChange"
        />
      </div>
    </section>

    <el-drawer v-model="detailVisible" size="720px" :close-on-press-escape="!reviewPending" :title="detail?.id ? `处方 #${detail.id}` : '处方详情'">
      <el-skeleton v-if="detailLoading" :rows="8" animated />

      <template v-else-if="detail">
        <section class="detail-section">
          <h3>处方概览</h3>
          <div class="summary-grid">
            <article class="summary-card">
              <strong>{{ detail.patientName }}</strong>
              <span>院内患者 ID：{{ detail.hospitalPatientId }}</span>
              <span>当前状态：{{ statusText(detail.status) }}</span>
            </article>
            <article class="summary-card">
              <strong>OCR</strong>
              <span>{{ ocrStatusText(detail.ocrStatus) }}</span>
              <span>置信度：{{ detail.ocrConfidence || '--' }}</span>
            </article>
          </div>
        </section>

        <section v-if="reviewPending || detail.ocrRawText || detail.ocrFailureReason || detail.ocrReviewWarnings?.length" class="detail-section">
          <h3>OCR 识别详情</h3>
          <el-alert
            v-if="detail.ocrReviewWarnings?.length"
            type="warning"
            :closable="false"
            :title="ocrWarningText"
            show-icon
          />
          <p v-if="reviewPending" class="review-hint">OCR 置信度不代表药品条目完整，请以原图为准。</p>
          <el-alert
            v-if="detail.ocrFailureReason"
            type="warning"
            :closable="false"
            :title="`${reviewPending ? 'OCR 需要人工复核' : 'OCR 识别记录'}：${detail.ocrFailureReason}`"
            show-icon
          />
          <el-collapse v-if="detail.ocrRawText">
            <el-collapse-item title="查看 OCR 原文" name="ocr-raw">
              <pre class="ocr-raw">{{ detail.ocrRawText }}</pre>
            </el-collapse-item>
          </el-collapse>
        </section>

        <section class="detail-section">
          <h3>处方原图</h3>
          <div v-if="detail.attachments?.length" class="attachment-list">
            <article v-for="attachment in detail.attachments" :key="attachment.id" class="attachment-card">
              <strong>{{ attachment.originalFilename }}</strong>
              <el-image
                v-if="attachmentMedia.get(attachment.downloadUrl)?.url"
                :key="imageAttempt"
                class="prescription-image"
                :src="attachmentMedia.get(attachment.downloadUrl)?.url"
                :preview-src-list="[attachmentMedia.get(attachment.downloadUrl)?.url]"
                preview-teleported
                fit="contain"
                alt="原始处方图片，点击放大核对"
                @load="imageStates[attachment.id] = 'loaded'"
                @error="markImageFailed(attachment.id)"
              />
              <span>{{ attachment.mimeType }} / {{ formatSize(attachment.sizeBytes) }}</span>
              <span v-if="imageStates[attachment.id] === 'loaded'">点击图片放大核对原始处方</span>
            </article>
          </div>
          <el-alert
            v-if="imageUnavailable"
            type="error"
            :closable="false"
            :title="reviewPending ? '原始处方图片暂不可用，请重试或驳回处方。' : '原始处方图片暂不可用。'"
            show-icon
          />
          <div v-if="imageUnavailable || imageRetrying">
            <el-button :loading="imageRetrying" :disabled="submitLoading" @click="retryImages">重试加载原图</el-button>
          </div>
        </section>

        <section class="detail-section">
          <div class="section-header">
            <h3>{{ reviewPending ? '药品项（OCR 预填 / 人工确认）' : '药品项' }}</h3>
            <el-button v-if="reviewPending" :disabled="submitLoading" @click="addItem">新增药品项</el-button>
          </div>
          <template v-if="reviewPending">
            <div class="section-header review-count">
              <label for="original-item-count">原图药品条数</label>
              <el-input
                id="original-item-count"
                v-model="originalItemCount"
                inputmode="numeric"
                placeholder="看原图后填写"
                :disabled="!imagesReady || submitLoading"
                @update:model-value="clearItemReviews"
              />
              <span>已核对 {{ reviewedItemCount }} / {{ editableItems.length }} 条</span>
            </div>
            <p class="review-hint" aria-live="polite">
              {{ reviewProgress }}
            </p>
          </template>
          <p v-else class="review-hint">
            {{ detail.status === 'REJECTED' ? '记录药品' : '已复核药品' }} {{ editableItems.length }} 条
          </p>
          <div class="item-list">
            <article v-for="(item, index) in editableItems" :key="item.reviewKey" class="item-card">
              <div class="item-heading">
                <el-tag size="small" :type="item.source === 'OCR' ? 'success' : 'info'" effect="plain">
                  {{ item.source === 'OCR' ? 'OCR 草稿' : (item.source === 'EDITED' ? '人工复核' : '人工录入') }}
                </el-tag>
              </div>
              <div class="item-grid">
                <el-input v-model="item.drugName" placeholder="药品名称" aria-label="药品名称" :disabled="!reviewPending || submitLoading" @update:model-value="item.reviewed = false" />
                <el-input v-model="item.drugSpec" placeholder="规格" aria-label="规格" :disabled="!reviewPending || submitLoading" @update:model-value="item.reviewed = false" />
                <el-input v-model="item.dosage" placeholder="剂量" aria-label="剂量" :disabled="!reviewPending || submitLoading" @update:model-value="item.reviewed = false" />
                <el-input v-model="item.frequency" placeholder="频次" aria-label="频次" :disabled="!reviewPending || submitLoading" @update:model-value="item.reviewed = false" />
                <el-input v-model="item.route" placeholder="给药途径" aria-label="给药途径" :disabled="!reviewPending || submitLoading" @update:model-value="item.reviewed = false" />
                <el-input-number v-model="item.durationDays" :min="1" :max="365" placeholder="疗程（天）" aria-label="疗程（天）" controls-position="right" :disabled="!reviewPending || submitLoading" @input="item.reviewed = false" @update:model-value="item.reviewed = false" />
              </div>
              <p v-if="reviewPending && missingItemFields(item).length" class="review-hint">
                待核对 {{ missingItemFields(item).join('、') }}。原图未载明的字段可留空，药品名称必填。
              </p>
              <div v-if="reviewPending" class="item-actions">
                <el-checkbox
                  v-model="item.reviewed"
                  :disabled="!imagesReady || submitLoading || !item.drugName.trim()"
                >第 {{ index + 1 }} 条已对照原图核对</el-checkbox>
                <el-button link type="danger" :disabled="submitLoading" @click="removeItem(index)">删除</el-button>
              </div>
            </article>
          </div>
        </section>

        <section class="detail-section" v-if="detail.pendingDdiScreenings?.length">
          <h3>DDI 风险提示</h3>
          <el-alert
            v-if="reviewPending"
            title="检测到高风险联用，必须先逐条确认后才能完成复核。"
            type="warning"
            :closable="false"
            show-icon
            class="ddi-banner"
          />
          <AdminDdiRiskCardList
            v-model="expandedScreeningKey"
            :alerts="detail.pendingDdiScreenings"
            :show-confirm-button="reviewPending && !submitLoading"
            :show-confirm-state="true"
            :show-confirmation-note="true"
            @confirm="handleConfirmScreening"
          />
        </section>

        <section class="drawer-actions">
          <el-button v-if="detail.patientId" type="info" plain @click="goToPatientPlan">前往患者计划</el-button>
          <el-button v-if="reviewPending" :disabled="submitLoading" @click="handleReject">驳回处方</el-button>
          <el-button
            v-if="reviewPending"
            type="primary"
            :disabled="!canSubmit"
            :loading="submitLoading"
            @click="handleConfirm"
          >提交复核</el-button>
        </section>
      </template>
    </el-drawer>
  </section>
</template>

<script setup>
import { useAttachmentMedia } from '@/utils/attachmentMedia'
import { careOperatorText } from '@/utils/careOperator'
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AdminDdiRiskCardList from '@/components/ddi/AdminDdiRiskCardList.vue'
import {
  confirmDdiScreening,
  confirmPrescription,
  getPrescriptionDetail,
  getPrescriptions,
  rejectPrescription
} from '@/modules/pharmacist/api/prescriptions'

const router = useRouter()
const loading = ref(false)
const detailLoading = ref(false)
const submitLoading = ref(false)
const errorMessage = ref('')
const prescriptions = ref([])
const total = ref(0)
const detailVisible = ref(false)
const detail = ref(null)
const editableItems = ref([])
const expandedScreeningKey = ref('')
const originalItemCount = ref('')
const imageStates = ref({})
const imageAttempt = ref(0)
const imageRetrying = ref(false)
let detailRequestId = 0
let nextReviewKey = 0

const isPendingReview = (status) => status === 'UPLOADED' || status === 'OCR_DONE'
const reviewPending = computed(() => isPendingReview(detail.value?.status))
const ocrWarningText = computed(() => {
  if (detail.value?.ocrReviewWarnings?.includes('PARTIAL_RECOGNITION')) {
    return reviewPending.value ? 'OCR 可能遗漏药品或字段，请对照原图逐条核对并补录。' : 'OCR 可能遗漏药品或字段。'
  }
  return reviewPending.value ? 'OCR 结果需要人工核对，请查看原图逐条检查。' : 'OCR 识别结果有警告。'
})
const attachments = computed(() => detail.value?.attachments ?? [])
const imagesReady = computed(() =>
  attachments.value.length > 0 &&
  attachments.value.every((attachment) => imageStates.value[attachment.id] === 'loaded')
)
const imageUnavailable = computed(() =>
  !attachments.value.length ||
  attachments.value.some((attachment) => attachmentMedia.get(attachment.downloadUrl)?.failed || imageStates.value[attachment.id] === 'error')
)
const parsedItemCount = computed(() => {
  const count = Number(originalItemCount.value)
  return /^\d+$/.test(originalItemCount.value) && count > 0 && count <= 2147483647 ? count : null
})
const reviewedItemCount = computed(() => editableItems.value.filter((item) => item.reviewed).length)
const reviewProgress = computed(() => {
  if (!imagesReady.value) return '请先查看已加载的处方原图。'
  if (parsedItemCount.value === null) return '请根据原图填写药品条数（正整数）。'
  if (parsedItemCount.value !== editableItems.value.length) return '条数不一致，请按原图新增或删除药品项。'
  if (editableItems.value.some((item) => !item.drugName.trim())) return '请填写每条药品的名称。'
  if (reviewedItemCount.value !== editableItems.value.length) return '请对照原图逐条核对并勾选。'
  return ''
})
const canSubmit = computed(() => reviewPending.value && !submitLoading.value && !imageRetrying.value && !reviewProgress.value)

const query = reactive({
  keyword: '',
  status: '',
  pageNo: 1,
  pageSize: 10
})

const loadPrescriptions = async () => {
  loading.value = true
  errorMessage.value = ''
  try {
    const response = await getPrescriptions({
      keyword: query.keyword || undefined,
      status: query.status || undefined,
      pageNo: query.pageNo,
      pageSize: query.pageSize
    })
    prescriptions.value = response.data.list || []
    total.value = response.data.total || 0
  } catch (error) {
    prescriptions.value = []
    total.value = 0
    errorMessage.value = error.message || '处方列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

const openDetail = async (id) => {
  const requestId = ++detailRequestId
  detailVisible.value = true
  detailLoading.value = true
  imageRetrying.value = false
  submitLoading.value = false
  showDetail(null)
  try {
    const response = await getPrescriptionDetail(id)
    if (isCurrentDetail(requestId)) showDetail(response.data)
  } catch (error) {
    if (isCurrentDetail(requestId)) {
      ElMessage.error(error.message || '处方详情加载失败')
      detailVisible.value = false
    }
  } finally {
    if (requestId === detailRequestId) detailLoading.value = false
  }
}

const isCurrentDetail = (requestId) => requestId === detailRequestId && detailVisible.value

const createReviewItem = (item = {}) => ({
  reviewKey: ++nextReviewKey,
  reviewed: false,
  drugName: item.drugName || '',
  drugSpec: item.drugSpec || '',
  dosage: item.dosage || '',
  frequency: item.frequency || '',
  route: item.route || '',
  durationDays: item.durationDays ?? null,
  source: item.source || 'MANUAL'
})

const showDetail = (data) => {
  detail.value = data
  expandedScreeningKey.value = ''
  originalItemCount.value = ''
  imageStates.value = {}
  imageAttempt.value += 1
  editableItems.value = data?.items?.map(createReviewItem) ?? []
  if (reviewPending.value && !editableItems.value.length) addItem()
}

const clearItemReviews = () => {
  editableItems.value.forEach((item) => { item.reviewed = false })
}

const markImageFailed = (id) => {
  imageStates.value[id] = 'error'
  clearItemReviews()
}

const attachmentMedia = useAttachmentMedia(
  () => detailVisible.value ? attachments.value : [],
  () => imageAttempt.value,
  path => {
    for (const attachment of attachments.value.filter(item => item.downloadUrl === path)) markImageFailed(attachment.id)
  }
)

const retryImages = async () => {
  if (!detail.value?.id || imageRetrying.value) return
  const requestId = detailRequestId
  imageRetrying.value = true
  try {
    const response = await getPrescriptionDetail(detail.value.id)
    if (!isCurrentDetail(requestId)) return
    if (detail.value.status !== response.data.status) {
      showDetail(response.data)
      return
    }
    detail.value.attachments = response.data.attachments
    imageStates.value = {}
    imageAttempt.value += 1
  } catch (error) {
    if (isCurrentDetail(requestId)) ElMessage.error(error.message || '原始处方图片重新加载失败')
  } finally {
    if (requestId === detailRequestId) imageRetrying.value = false
  }
}

const missingItemFields = (item) => [
  !item.drugName.trim() && '药品名称',
  !item.drugSpec.trim() && '规格',
  !item.dosage.trim() && '剂量',
  !item.frequency.trim() && '频次',
  !item.route.trim() && '给药途径',
  item.durationDays == null && '疗程'
].filter(Boolean)

const addItem = () => {
  editableItems.value.push(createReviewItem())
}

const removeItem = (index) => {
  if (editableItems.value.length === 1) {
    editableItems.value[0] = createReviewItem()
    return
  }
  editableItems.value.splice(index, 1)
}

const handleSearch = () => {
  query.pageNo = 1
  loadPrescriptions()
}

const handlePageChange = (pageNo) => {
  query.pageNo = pageNo
  loadPrescriptions()
}

const buildSubmitItems = () =>
  editableItems.value.map((item) => ({
    drugName: item.drugName.trim(),
    drugSpec: item.drugSpec.trim(),
    dosage: item.dosage.trim(),
    frequency: item.frequency.trim(),
    route: item.route.trim(),
    durationDays: item.durationDays ?? null,
    reviewed: item.reviewed
  }))

const reloadDdiScreenings = async (id, requestId) => {
  const response = await getPrescriptionDetail(id)
  if (!isCurrentDetail(requestId) || !reviewPending.value) return
  if (!isPendingReview(response.data.status)) {
    showDetail(response.data)
    return
  }
  detail.value.pendingDdiScreenings = response.data.pendingDdiScreenings
}

const refreshAfterConflict = async (error, id, requestId) => {
  if ((error.response?.data?.msg ?? error.message) !== 'PRESCRIPTION_REVIEW_STATE_CONFLICT') return false
  if (isCurrentDetail(requestId)) {
    ElMessage.warning('处方已被处理，正在刷新复核结果。')
    await Promise.all([openDetail(id), loadPrescriptions()])
  }
  return true
}

const handleConfirm = async () => {
  if (!canSubmit.value) return
  const id = detail.value.id
  const requestId = detailRequestId
  submitLoading.value = true
  try {
    const response = await confirmPrescription(id, {
      originalItemCount: parsedItemCount.value,
      items: buildSubmitItems()
    })
    if (isCurrentDetail(requestId)) showDetail(response.data)
    ElMessage.success('处方复核已完成')
    await loadPrescriptions()
  } catch (error) {
    if (!isCurrentDetail(requestId) || await refreshAfterConflict(error, id, requestId)) return
    if ((error.response?.data?.code ?? error.code) === 40013 ||
        (error.response?.data?.msg ?? error.message) === 'DDI_CONFIRM_REQUIRED') {
      ElMessage.warning('检测到高风险联用，请先确认 DDI 风险后再继续提交')
      await reloadDdiScreenings(id, requestId).catch(() => ElMessage.error('风险提示加载失败，请重新提交复核以重试。'))
    }
  } finally {
    if (requestId === detailRequestId) submitLoading.value = false
  }
}

const handleConfirmScreening = async (screeningId) => {
  if (!reviewPending.value || submitLoading.value) return
  const id = detail.value.id
  const requestId = detailRequestId
  submitLoading.value = true
  try {
    await confirmDdiScreening(screeningId, { note: '药师已确认继续使用' })
    await reloadDdiScreenings(id, requestId)
    ElMessage.success('DDI 风险已确认')
  } catch (error) {
    ElMessage.error(error.message || 'DDI 风险确认失败')
  } finally {
    if (requestId === detailRequestId) submitLoading.value = false
  }
}

const handleReject = async () => {
  if (!reviewPending.value || submitLoading.value) return
  const id = detail.value.id
  const requestId = detailRequestId
  submitLoading.value = true
  try {
    const { value } = await ElMessageBox.prompt('请输入驳回原因', '驳回处方', {
      confirmButtonText: '确认驳回',
      cancelButtonText: '取消',
      inputPlaceholder: '例如：图片不清晰，需要重新上传',
      inputValidator: (input) => Boolean(input && input.trim()),
      inputErrorMessage: '请填写驳回原因'
    })
    if (!isCurrentDetail(requestId)) return
    const response = await rejectPrescription(id, { reason: value })
    if (isCurrentDetail(requestId)) showDetail(response.data)
    ElMessage.success('处方已驳回')
    await loadPrescriptions()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') {
      if (await refreshAfterConflict(error, id, requestId)) return
      ElMessage.error(error.message || '处方驳回失败')
    }
  } finally {
    if (requestId === detailRequestId) submitLoading.value = false
  }
}

const goToPatientPlan = () => {
  if (!detail.value?.patientId) {
    return
  }
  detailVisible.value = false
  router.push({
    path: '/patient/info',
    query: {
      id: String(detail.value.patientId),
      focus: 'plan'
    }
  })
}

const statusTagType = (status) => {
  switch (status) {
    case 'PHARMACIST_CONFIRMED':
    case 'PLAN_GENERATED':
      return 'success'
    case 'REJECTED':
      return 'danger'
    default:
      return 'warning'
  }
}

const statusText = (status) => {
  switch (status) {
    case 'UPLOADED':
      return '待复核'
    case 'OCR_DONE':
      return 'OCR 已预填'
    case 'PHARMACIST_CONFIRMED':
      return '已复核'
    case 'PLAN_GENERATED':
      return '计划已生成'
    case 'REJECTED':
      return '已驳回'
    default:
      return status || '--'
  }
}

const ocrStatusText = (status) => {
  switch (status) {
    case 'HIGH_CONFIDENCE':
      return '高置信度'
    case 'LOW_CONFIDENCE':
      return '低置信度'
    case 'SUCCESS':
      return '已识别'
    default:
      return status || '待人工复核'
  }
}

const formatDate = (value) => (value ? new Date(value).toLocaleString('zh-CN') : '--')

const formatSize = (size) => {
  if (!size && size !== 0) {
    return '--'
  }
  if (size < 1024 * 1024) {
    return `${Math.round(size / 1024)} KB`
  }
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

loadPrescriptions()
</script>

<style lang="scss" scoped>
.query-bar {
  flex: 0 1 720px;
  justify-content: flex-end;
}

.query-select {
  width: 160px;
}

.detail-section h3,
.summary-card strong,
.attachment-card strong,
.ddi-card strong {
  margin: 0;
  color: var(--pro-text-primary);
}

.summary-card span,
.attachment-card span,
.ddi-card p,
.review-hint {
  margin: 0;
  color: var(--pro-text-secondary);
}

.detail-section {
  display: grid;
  gap: 16px;
  margin-bottom: 24px;
}

.summary-grid,
.item-list,
.item-grid,
.attachment-list,
.ddi-list {
  display: grid;
  gap: 16px;
}

.ddi-list {
  display: none;
}

.summary-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.summary-card,
.attachment-card,
.item-card,
.ddi-card {
  display: grid;
  gap: 8px;
  padding: 16px;
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-md);
  background: var(--pro-bg-secondary);
}

.item-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.prescription-image {
  width: 100%;
  height: 240px;
  border-radius: var(--pro-radius-sm);
}

.item-actions,
.drawer-actions,
.section-header,
.ddi-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.drawer-actions {
  justify-content: flex-end;
}

.review-count {
  flex-wrap: wrap;
  justify-content: flex-start;
}

.review-count .el-input {
  width: 150px;
}

.item-heading {
  display: flex;
  justify-content: flex-start;
  margin-bottom: 2px;
}

.ocr-raw {
  margin: 0;
  padding: 12px;
  border-radius: var(--pro-radius-sm);
  background: var(--pro-bg-secondary);
  color: var(--pro-text-primary);
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.6;
}

.ddi-banner {
  margin-bottom: 4px;
}

@media (max-width: 1024px) {
  .query-select {
    width: 100%;
  }

  .summary-grid,
  .item-grid {
    display: grid;
  }
}
</style>
