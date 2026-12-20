<template>
  <section class="srm-panel">
    <h4 class="srm-panel__title">本批筛查结果</h4>
    <el-alert v-if="blocked" type="warning" :closable="false"
      :title="detail.screeningStatus ? '筛查待核，重新筛查成功前不能确认接收或转入计划。' : '暂无筛查记录'" />
    <p v-if="detail.patientContext?.medicationRiskCheckedAt">
      最近成功筛查 {{ detail.patientContext.medicationRiskCheckedAt }}
    </p>
    <AdminDdiRiskCardList v-if="detail.patientContext?.medicationRiskCards?.length"
      v-model="expandedRiskKey" :alerts="detail.patientContext.medicationRiskCards" />
    <p v-else-if="!blocked">最近一次筛查未返回高、中风险提示。</p>
    <el-button v-if="!readonly" :loading="actionLoading === 'rescreen'" :disabled="Boolean(actionLoading)" @click="rescreen">
      重新筛查
    </el-button>
    <h4 class="srm-panel__title">自报药品列表</h4>

    <el-alert v-if="loadError" title="自报药物加载失败，请重试" type="error" :closable="false"><el-button text @click="loadMedications">重试</el-button></el-alert>
    <div v-if="loading" class="srm-panel__loading">
      <el-skeleton :rows="3" animated />
    </div>

    <el-empty v-else-if="medications.length === 0" description="暂无自报药品" :image-size="60" />

    <div v-else class="srm-list">
      <div v-for="med in medications" :key="med.id" class="srm-item">
        <div class="srm-item__info">
          <span class="srm-item__name">{{ med.drugName }}</span>
          <span class="srm-item__meta">操作人：{{ careOperatorText(med.careOperator, med.operatorType === 'FAMILY' ? '亲情号' : '本人') }}</span>
          <span v-if="med.dosage" class="srm-item__meta">{{ med.dosage }}</span>
          <span v-if="med.notes" class="srm-item__meta">备注：{{ med.notes }}</span>
          <el-tag :type="statusTagType(med.status)" size="small" effect="plain" class="srm-item__tag">
            {{ statusText(med.status) }}
          </el-tag>
        </div>
        <div v-if="(med.status === 'PENDING' || (!mobile && med.status === 'ACTIVE')) && !readonly" class="srm-item__actions">
          <el-button v-if="med.status === 'PENDING'" type="success" size="small" :disabled="blocked || Boolean(actionLoading)" :loading="actionLoading === `ack-${med.id}`" @click="acknowledge(med)">
            已知晓
          </el-button>
          <el-button type="danger" size="small" plain :disabled="mobile && Boolean(actionLoading)" :loading="actionLoading === `rej-${med.id}`" @click="openRejectDialog(med)">
            {{ med.status === 'ACTIVE' ? '停用' : '驳回' }}
          </el-button>
          <el-button v-if="!mobile" size="small" plain :disabled="blocked || Boolean(actionLoading)" @click="goToTransfer(med)">
            转入正式计划
          </el-button>
        </div>
      </div>
    </div>

    <p v-if="mobile" class="srm-mobile-tip">转入正式用药计划请在电脑工作台完成。</p>
    <el-dialog v-model="rejectDialogVisible" :title="rejectingMed?.status === 'ACTIVE' ? '停用原因' : '驳回原因'" :width="mobile ? '90%' : '380px'" :append-to-body="true">
      <el-input
        v-model="rejectReason"
        type="textarea"
        :rows="3"
        :placeholder="mobile ? '请输入驳回原因' : '请输入原因（可选）'"
      />
      <template #footer>
        <el-button @click="rejectDialogVisible = false">取消</el-button>
        <el-button type="danger" :disabled="readonly || (mobile && (!rejectReason.trim() || Boolean(actionLoading)))" :loading="actionLoading === `rej-${rejectingId}`" @click="confirmReject">{{ rejectingMed?.status === 'ACTIVE' ? '确认停用' : '确认驳回' }}</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { careOperatorText } from '@/utils/careOperator'
import { ElMessage } from 'element-plus'
import AdminDdiRiskCardList from '@/components/ddi/AdminDdiRiskCardList.vue'
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  rescreenSelfReport,
  acknowledgeSelfReportedMedication,
  getSelfReportedMedicationsForWorkOrder,
  rejectSelfReportedMedication
} from '@/modules/pharmacist/api/workorders'

const props = defineProps({
  detail: { type: Object, required: true },
  orderId: { type: [Number, String], required: true },
  patientId: { type: [Number, String], default: null },
  mobile: { type: Boolean, default: false },
  readonly: { type: Boolean, default: false }
})

const emit = defineEmits(['refresh', 'pending'])

const blocked = computed(() => props.detail.screeningStatus !== 'COMPLETED')
const expandedRiskKey = ref('')
const rescreen = async () => {
  if (props.readonly || actionLoading.value) return
  actionLoading.value = 'rescreen'
  try {
    const response = await rescreenSelfReport(props.orderId)
    const status = response.data?.data ?? response.data
    if (status === 'COMPLETED') ElMessage.success('筛查完成')
    else ElMessage.warning('筛查尚未完成，请稍后重试')
    emit('refresh')
  } catch (e) {
    ElMessage.error(e?.message || '复筛失败')
  } finally {
    actionLoading.value = null
  }
}

const router = useRouter()
const loading = ref(false)
const medications = ref([])
const loadError = ref(false)
const actionLoading = ref(null)

const rejectDialogVisible = ref(false)
const rejectReason = ref('')
const rejectingMed = ref(null)
const rejectingId = ref(null)

const loadMedications = async () => {
  if (!props.orderId) return
  loading.value = true
  loadError.value = false
  try {
    const res = await getSelfReportedMedicationsForWorkOrder(props.orderId)
    medications.value = res.data?.data ?? res.data ?? []
    emit('pending', medications.value.some((med) => med.status === 'PENDING'))
  } catch {
    medications.value = []
    loadError.value = true
  } finally {
    loading.value = false
  }
}

const acknowledge = async (med) => {
  if (props.readonly || (props.mobile && actionLoading.value)) return
  actionLoading.value = `ack-${med.id}`
  try {
    await acknowledgeSelfReportedMedication(props.orderId, med.id)
    ElMessage.success('已确认知晓')
    await loadMedications()
    emit('refresh')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    actionLoading.value = null
  }
}

const openRejectDialog = (med) => {
  rejectingMed.value = med
  rejectingId.value = med.id
  rejectReason.value = ''
  rejectDialogVisible.value = true
}

const confirmReject = async () => {
  if (!rejectingMed.value) return
  if (props.readonly || (props.mobile && actionLoading.value)) return
  if (props.mobile && !rejectReason.value.trim()) return
  actionLoading.value = `rej-${rejectingMed.value.id}`
  try {
    await rejectSelfReportedMedication(props.orderId, rejectingMed.value.id, rejectReason.value.trim())
    rejectDialogVisible.value = false
    ElMessage.success(rejectingMed.value.status === 'ACTIVE' ? '已停用' : '已驳回')
    await loadMedications()
    emit('refresh')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    actionLoading.value = null
  }
}

const goToTransfer = (med) => {
  if (!props.patientId) return
  router.push({
    path: '/patient/info',
    query: {
      id: String(props.patientId),
      focus: 'plan',
      selfReportedMedicationId: med.id,
      workOrderId: props.orderId
    }
  })
}

const statusText = (status) => {
  const map = {
    PENDING: '待审核',
    ACTIVE: '已确认',
    STOPPED: '已停用',
    TRANSFERRED: '已转正式计划'
  }
  return map[status] || status
}

const statusTagType = (status) => {
  const map = {
    PENDING: 'warning',
    ACTIVE: 'success',
    STOPPED: 'info',
    TRANSFERRED: 'primary'
  }
  return map[status] || 'info'
}

watch(() => props.orderId, loadMedications)
onMounted(loadMedications)
</script>

<style lang="scss" scoped>
.srm-panel {
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-lg);
  padding: 16px;
  background: var(--pro-bg-primary);
}

.srm-panel__title {
  margin: 0 0 16px;
  font-size: 14px;
  font-weight: 600;
  color: var(--pro-text-primary);
}

.srm-panel__loading {
  padding: 8px 0;
}

.srm-list {
  display: grid;
  gap: 12px;
}

.srm-item {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  padding: 12px;
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-sm);
  background: var(--pro-bg-secondary);
}

.srm-item__info {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.srm-item__name {
  font-weight: 600;
  color: var(--pro-text-primary);
  font-size: 14px;
}

.srm-item__meta {
  font-size: 12px;
  color: var(--pro-text-secondary);
}

.srm-item__tag {
  width: fit-content;
}

.srm-item__actions {
  display: flex;
  gap: 6px;
  align-items: center;
  flex-shrink: 0;
}
</style>
