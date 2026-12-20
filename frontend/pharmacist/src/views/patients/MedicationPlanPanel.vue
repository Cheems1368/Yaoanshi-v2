<template>
  <section class="panel">
    <div class="panel-header">
      <div>
        <h3>用药计划维护</h3>
        <span>在患者详情页内完成创建、版本更新、启用和任务查看。</span>
      </div>
      <div class="header-actions">
        <el-button :disabled="saving || activating || loading" v-if="!readOnly" @click="resetDraft">新建草稿</el-button>
        <el-button :loading="loading" :disabled="busy" @click="reloadCurrentPlan">刷新</el-button>
      </div>
    </div>

    <el-alert v-if="errorMessage" type="error" :closable="false" :title="errorMessage" show-icon />

    <div class="summary-grid">
      <article class="summary-card">
        <span class="card-label">当前版本</span>
        <strong>{{ currentPlanLabel }}</strong>
        <p>状态：{{ statusText(form.status || 'DRAFT') }}</p>
        <p>启用时间：{{ displayDate(form.confirmedAt) }}</p>
      </article>
      <article class="summary-card">
        <span class="card-label">未来 7 天任务</span>
        <strong>{{ taskRows.length }}</strong>
        <p>默认展示今天起 7 天内任务</p>
      </article>
    </div>

    <el-form label-position="top" class="detail-form" :disabled="readOnly">
      <div class="form-grid">
        <el-form-item label="计划名称">
          <el-input v-model="form.planName" placeholder="例如：高血压随访用药计划" />
        </el-form-item>

        <el-form-item label="来源类型">
          <el-select v-model="form.sourceType" placeholder="请选择来源">
            <el-option label="手工录入" value="MANUAL" />
            <el-option label="处方转计划" value="PRESCRIPTION" />
          </el-select>
        </el-form-item>

        <el-form-item label="生效开始">
          <el-input :model-value="form.status === 'ACTIVE' ? form.effectiveFrom : '启用时由服务端确定'" disabled />
        </el-form-item>

        <el-form-item label="生效结束">
          <el-date-picker
            v-model="form.effectiveTo"
            type="datetime"
            placeholder="可选"
            value-format="YYYY-MM-DD HH:mm:ss"
          />
        </el-form-item>
      </div>

      <el-form-item label="计划备注">
        <el-input v-model="form.notes" type="textarea" :rows="3" placeholder="记录用药说明、计划变更原因等" />
      </el-form-item>
    </el-form>

    <section class="items-section">
      <div class="section-header">
        <h4>计划药品项</h4>
        <el-button v-if="!readOnly" @click="addItem">新增药品</el-button>
      </div>
      <div class="item-list">
        <article v-for="(item, index) in form.items" :key="item.rowKey" class="item-card">
          <div v-if="item.sourceSelfReportedMedicationId" class="source-line">
            <span>自报 #{{ item.sourceSelfReportedMedicationId }} · 启用成功后转入</span>
            <el-tag v-if="item.dosage.trim() !== item.sourceDosage" type="warning">剂量已调整，启用前需确认</el-tag>
            <el-button link v-if="!readOnly" @click="detachSource(item)">解除关联</el-button>
          </div>
          <div class="item-grid">
            <el-input :disabled="readOnly" v-model="item.drugName" @input="onDrugName(item, $event)" placeholder="药品名称" />
            <el-input :disabled="readOnly" v-model="item.drugSpec" placeholder="规格" />
            <el-input :disabled="readOnly" v-model="item.dosage" placeholder="剂量" />
            <el-select :disabled="readOnly" v-model="item.frequencyCode" placeholder="频次">
              <el-option label="QD (每日一次)" value="QD" />
              <el-option label="BID (每日两次)" value="BID" />
              <el-option label="TID (每日三次)" value="TID" />
              <el-option label="QID (每日四次)" value="QID" />
              <el-option label="HS (睡前)" value="HS" />
              <el-option label="PRN (必要时)" value="PRN" />
            </el-select>
            <el-input :disabled="readOnly" v-model="item.timePointsText" placeholder="服药时间，多个用逗号分隔，如 08:00,14:00,20:00" />
            <el-select :disabled="readOnly" v-model="item.mealRelation" placeholder="与进餐关系">
              <el-option label="餐后" value="AFTER_MEAL" />
              <el-option label="餐前" value="BEFORE_MEAL" />
              <el-option label="不限" value="ANYTIME" />
            </el-select>
            <el-input :disabled="readOnly" v-model="item.route" placeholder="给药途径，例如 PO" />
            <el-input :disabled="readOnly" v-model="item.instructions" placeholder="用药说明" />
          </div>
          <div class="item-actions">
            <span>药品项 #{{ index + 1 }}</span>
            <el-button link type="danger" v-if="!readOnly" @click="removeItem(index)">删除</el-button>
          </div>
        </article>
      </div>
    </section>

    <div v-if="!readOnly" class="plan-actions">
      <el-button type="primary" :loading="saving" :disabled="busy" @click="saveDraft">保存草稿</el-button>
      <el-button type="success" :loading="saving" :disabled="busy" @click="saveAndActivate">保存并启用</el-button>
      <el-button v-if="form.id" type="warning" plain :disabled="busy || form.status !== 'DRAFT'" :loading="activating || (!!pendingCheck && !ddiDialogVisible)" @click="activateCurrentVersion">
        启用当前版本
      </el-button>
      <el-button v-if="form.id && form.status === 'ACTIVE'" type="danger" :disabled="busy" plain :loading="activating" @click="stopCurrentVersion">
        停用当前计划
      </el-button>
    </div>

    <el-dialog v-model="choosing" title="选择自报药物对应的计划项" width="520px" @closed="candidate = null">
      <template v-if="candidate">
        <p>自报 {{ candidate.drugName }} · {{ candidate.dosage || '未填写剂量' }}</p>
        <p>选择已有行会保留该行的计划剂量。已关联其他来源的行不可选。</p>
        <div v-for="item in matchingRows" :key="item.rowKey" class="source-line">
          <span>第 {{ form.items.indexOf(item) + 1 }} 行 · {{ item.dosage || '未填写剂量' }} · {{ item.frequencyCode }} · {{ item.timePointsText }}</span>
          <el-button :disabled="!!item.sourceSelfReportedMedicationId" @click="bindSource(item)">选择此行</el-button>
        </div>
      </template>
      <template #footer>
        <el-button @click="choosing = false">取消</el-button>
        <el-button @click="bindSource()">新增一行</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="conflictDialogVisible" title="未来已服药记录冲突" width="620px" :before-close="clearCheck" :close-on-click-modal="false">
      <p>旧计划已有以下未来剂次的有效服药记录。请为新计划每种药选择首次执行时点，并说明原因。</p>
      <ul>
        <li v-for="task in activationConflicts" :key="task.id">{{ task.drugName }}：{{ displayDate(task.scheduledAt) }}</li>
      </ul>
      <el-form label-position="top">
        <el-form-item v-for="item in form.items" :key="item.id" :label="`${item.drugName}（${item.timePointsText}）首次执行`">
          <el-date-picker v-model="firstExecutionChoices[item.id]" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" placeholder="选择计划时点" />
        </el-form-item>
        <el-form-item label="调整原因"><el-input v-model="conflictReason" type="textarea" :rows="2" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="clearCheck">取消</el-button>
        <el-button type="primary" @click="confirmConflictChoices">继续启用</el-button>
      </template>
    </el-dialog>

    <!-- DDI 告警确认对话框 -->
    <el-dialog v-model="ddiDialogVisible" title="用药风险提示" width="520px" :close-on-click-modal="false" @close="clearCheck">
      <p class="ddi-dialog-intro">启用该计划前检测到以下药物相互作用风险，请确认后继续：</p>
      <AdminDdiRiskCardList v-model="expandedDdiAlertKey" :alerts="pendingDdiAlerts" />
      <template #footer>
        <el-button @click="clearCheck">取消启用</el-button>
        <el-button type="warning" :loading="activating" @click="doActivate">已知晓风险，确认启用</el-button>
      </template>
    </el-dialog>

    <section class="tasks-section">
      <div class="section-header">
        <h4>未来 7 天任务</h4>
        <el-button :disabled="!form.id || loading" :loading="tasksLoading" @click="loadTasks(form.id)">刷新任务</el-button>
      </div>
      <el-alert v-if="tasksError" type="error" :closable="false" :title="tasksError" show-icon />
      <div class="table-scroll pro-table-scroll">
        <el-table :data="taskRows" border table-layout="auto" empty-text="暂无任务">
          <el-table-column prop="scheduledAt" label="计划时间" min-width="180">
            <template #default="{ row }">{{ displayDate(row.scheduledAt) }}</template>
          </el-table-column>
          <el-table-column prop="drugName" label="药品" min-width="160" show-overflow-tooltip />
          <el-table-column prop="dosage" label="剂量" min-width="120" show-overflow-tooltip />
          <el-table-column prop="status" label="状态" min-width="120">
            <template #default="{ row }">{{ taskStatusText(row.status) }}</template>
          </el-table-column>
          <el-table-column prop="notificationStatus" label="提醒状态" min-width="140" show-overflow-tooltip />
        </el-table>
      </div>
    </section>

    <section class="report-section">
      <div class="section-header">
        <h4>本计划用药依从性</h4>
        <el-button :disabled="!adherenceReport || loading" @click="downloadReport">下载 CSV</el-button>
      </div>
      <template v-if="form.id">
        <el-radio-group v-model="reportDays" :disabled="loading" aria-label="本计划统计范围" @change="loadReport(form.id)">
          <el-radio-button :label="7">近 7 天</el-radio-button>
          <el-radio-button :label="30">近 30 天</el-radio-button>
        </el-radio-group>
        <p v-if="reportLoading" role="status">正在加载报表</p>
        <div v-else-if="reportError" class="report-error">
          <el-alert type="error" :closable="false" :title="reportError" show-icon />
          <el-button :disabled="loading" @click="loadReport(form.id)">重试报表</el-button>
        </div>
        <template v-else-if="adherenceReport">
          <AdherenceWindow :stats="adherenceReport.stats" />
          <p>自报按时服药率：{{ adherenceReport.stats.selfReportedOnTimeRate ? adherenceReport.stats.selfReportedOnTimeRate + '%' : '暂无数据' }}（{{ adherenceReport.stats.onTimeTakenTasks }} / {{ adherenceReport.stats.onTimeDueTasks }}）</p>
          <p>提前超过 60 分钟：{{ adherenceReport.stats.earlyOver60Minutes }} 次</p>
        </template>
      </template>
      <el-empty v-else description="保存计划后可查看报表" />
    </section>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AdminDdiRiskCardList from '@/components/ddi/AdminDdiRiskCardList.vue'
import AdherenceWindow from '@/views/patients/AdherenceWindow.vue'
import {
  activateMedicationPlan,
  stopMedicationPlan,
  getMedicationPlanActivationConflicts,
  createMedicationPlan,
  getMedicationPlan,
  getMedicationPlanAdherenceReport,
  getMedicationPlanDdiCheck,
  getMedicationPlanTasks,
  updateMedicationPlan
} from '@/modules/pharmacist/api/medicationPlans'
import {
  getSelfReportedMedicationTransferPrefill
} from '@/modules/pharmacist/api/workorders'

const props = defineProps({
  readOnly: { type: Boolean, default: false },
  patientId: {
    type: Number,
    required: true
  },
  latestPlanId: {
    type: Number,
    default: null
  }
})

const emit = defineEmits(['plan-updated'])

const route = useRoute()
const router = useRouter()
const loading = ref(false)
const saving = ref(false)
const activating = ref(false)
const errorMessage = ref('')
const taskRows = ref([])
const tasksLoading = ref(false)
const tasksError = ref('')
const reportDays = ref(7)
const reportLoading = ref(false)
const reportError = ref('')
const adherenceReport = shallowRef(null)
let planRequest = 0
let tasksRequest = 0
let reportRequest = 0

const ddiDialogVisible = ref(false)
const pendingDdiAlerts = ref([])
const pendingCheck = shallowRef(null)
const busy = computed(() => loading.value || saving.value || activating.value || !!pendingCheck.value)
const screeningError = '用药风险筛查未完成，计划未启用，请重试'
const activationConflicts = ref([])
const conflictDialogVisible = ref(false)
const firstExecutionChoices = reactive({})
const conflictReason = ref('')
const clearCheck = () => {
  conflictDialogVisible.value = false
  pendingCheck.value = null
  pendingDdiAlerts.value = []
  ddiDialogVisible.value = false
}
let disposed = false
onBeforeUnmount(() => {
  disposed = true
  clearCheck()
})
const expandedDdiAlertKey = ref('')
let rowKey = 0
let savedForm = ''
const candidate = ref(null)
const choosing = ref(false)
const matchingRows = computed(() => form.items.filter(item => item.drugName.trim() === candidate.value?.drugName?.trim()))

const createEmptyItem = () => ({
  rowKey: ++rowKey,
  drugName: '',
  drugSpec: '',
  dosage: '',
  frequencyCode: 'BID',
  timePointsText: '08:00,20:00',
  mealRelation: 'AFTER_MEAL',
  route: 'PO',
  instructions: ''
})

const form = reactive({
  id: null,
  versionNo: null,
  status: 'DRAFT',
  planName: '',
  sourceType: 'MANUAL',
  effectiveFrom: '',
  effectiveTo: '',
  notes: '',
  confirmedAt: '',
  items: [createEmptyItem()]
})

const currentPlanLabel = computed(() => {
  if (!form.id) {
    return '未创建'
  }
  return `V${form.versionNo || 1} / #${form.id}`
})

const hydratePlan = (plan) => {
  clearCheck()
  if (form.id !== plan?.id) {
    clearDerivedData()
    reportDays.value = 7
  }
  form.id = plan?.id || null
  form.versionNo = plan?.versionNo || null
  form.status = plan?.status || 'DRAFT'
  form.planName = plan?.planName || ''
  form.sourceType = plan?.sourceType || 'MANUAL'
  form.effectiveFrom = toPickerValue(plan?.effectiveFrom) || toPickerValue(new Date().toISOString())
  form.effectiveTo = toPickerValue(plan?.effectiveTo)
  form.notes = plan?.notes || ''
  form.confirmedAt = plan?.confirmedAt || ''
  form.items = plan?.items?.length
    ? plan.items.map((item) => ({
        rowKey: ++rowKey,
        id: item.id,
        sourceSelfReportedMedicationId: plan.status === 'DRAFT' ? item.sourceSelfReportedMedicationId : null,
        sourceDosage: item.sourceDosage ?? null,
        sourceName: item.drugName,
        drugName: item.drugName || '',
        drugSpec: item.drugSpec || '',
        dosage: item.dosage || '',
        frequencyCode: item.frequencyCode || 'BID',
        timePointsText: Array.isArray(item.timePoints) ? item.timePoints.join(',') : '',
        mealRelation: item.mealRelation || 'AFTER_MEAL',
        route: item.route || 'PO',
        instructions: item.instructions || ''
      }))
    : [createEmptyItem()]
  savedForm = JSON.stringify(form)
  choosing.value = false
  candidate.value = null
}

const resetDraft = () => {
  errorMessage.value = ''
  hydratePlan({
    status: 'DRAFT',
    sourceType: 'MANUAL',
    effectiveFrom: new Date().toISOString(),
    items: [createEmptyItem()]
  })
}

const detachSource = item => {
  item.sourceSelfReportedMedicationId = null
  item.sourceDosage = null
  item.sourceName = null
}

const onDrugName = (item, name) => {
  if (item.sourceSelfReportedMedicationId && item.sourceName.trim() !== name.trim()) {
    detachSource(item)
    ElMessage.warning('药名已修改，已解除自报关联')
  }
}

const bindSource = existing => {
  const source = candidate.value
  if (!source || existing?.sourceSelfReportedMedicationId) return
  const target = existing || (form.items.length === 1 && !form.items[0].drugName ? form.items[0] : null)
  const item = target || createEmptyItem()
  if (!existing) {
    item.drugName = source.drugName
    item.dosage = source.dosage || ''
  }
  item.sourceSelfReportedMedicationId = source.selfReportedMedicationId
  item.sourceDosage = source.dosage ?? null
  item.sourceName = source.drugName
  if (!target) form.items.push(item)
  if (!form.planName) form.planName = '自报药物转入计划'
  choosing.value = false
  candidate.value = null
  ElMessage.info('已关联自报来源，启用计划后完成转入')
}

const applyTransferPrefill = async () => {
  if (props.readOnly) return
  const { workOrderId, selfReportedMedicationId } = route.query
  if (!workOrderId || !selfReportedMedicationId) return
  const version = form.id
  try {
    const { data } = await getSelfReportedMedicationTransferPrefill(workOrderId, selfReportedMedicationId)
    if (disposed || form.id !== version || route.query.selfReportedMedicationId !== selfReportedMedicationId) return
    if (String(data.patientId) !== String(props.patientId) || String(data.selfReportedMedicationId) !== selfReportedMedicationId) {
      throw new Error('自报药物与当前患者或来源不匹配')
    }
    const index = form.items.findIndex(item => item.sourceSelfReportedMedicationId === data.selfReportedMedicationId)
    if (index >= 0) {
      ElMessage.info(`该自报已关联第 ${index + 1} 行`)
    } else {
      candidate.value = data
      if (matchingRows.value.length) choosing.value = true
      else bindSource()
    }
    const query = { ...route.query }
    delete query.workOrderId
    delete query.selfReportedMedicationId
    await router.replace({ query })
  } catch (error) {
    errorMessage.value = error.message || '自报药物预填失败，请返回工单重试'
  }
}

const loadPlan = async (planId) => {
  const request = ++planRequest
  clearCheck()
  clearDerivedData()
  if (!planId) {
    loading.value = false
    resetDraft()
    await applyTransferPrefill()
    return
  }
  loading.value = true
  errorMessage.value = ''
  try {
    const response = await getMedicationPlan(planId)
    if (disposed || request !== planRequest) return
    hydratePlan(response.data)
    loadDerivedData(response.data.id)
  } catch (error) {
    if (disposed || request !== planRequest) return
    resetDraft()
    errorMessage.value = error.message || '用药计划加载失败，请稍后重试'
  } finally {
    if (request === planRequest) loading.value = false
  }
  await applyTransferPrefill()
}

const clearDerivedData = () => {
  tasksRequest++
  reportRequest++
  taskRows.value = []
  tasksLoading.value = false
  tasksError.value = ''
  adherenceReport.value = null
  reportLoading.value = false
  reportError.value = ''
}

const loadDerivedData = (planId) => {
  loadTasks(planId)
  loadReport(planId)
}

const loadTasks = async (planId) => {
  if (!planId) return
  const request = ++tasksRequest
  tasksLoading.value = true
  tasksError.value = ''
  const today = new Date()
  const dateFrom = formatDateOnly(today)
  const dateTo = formatDateOnly(new Date(today.getTime() + 6 * 24 * 60 * 60 * 1000))
  try {
    const { data } = await getMedicationPlanTasks(planId, { dateFrom, dateTo })
    if (!disposed && request === tasksRequest) taskRows.value = data || []
  } catch {
    if (!disposed && request === tasksRequest) tasksError.value = '任务加载失败，请重试'
  } finally {
    if (request === tasksRequest) tasksLoading.value = false
  }
}

const reportCountFields = ['totalTasks', 'completedTasks', 'missedTasks', 'skippedTasks', 'unrecordedTasks', 'reviewTasks']

const parseReport = (csv, planId) => {
  const [header, row, extra] = csv.trim().split(/\r?\n/)
  if (!row || extra) return null
  const values = row.split(',')
  const fields = header.split(',')
  if (values.length !== fields.length) return null
  const stats = Object.fromEntries(fields.map((key, index) => [key, values[index]]))
  if (stats.planId !== String(planId) || !stats.from || !stats.to || Number.isNaN(Date.parse(stats.asOf))) return null
  for (const key of reportCountFields) {
    if (!/^\d+$/.test(stats[key])) return null
    stats[key] = Number(stats[key])
  }
  if (stats.totalTasks > 0 && (!stats.adherenceRate || !Number.isFinite(Number(stats.adherenceRate)))) return null
  return stats
}

const loadReport = async (planId) => {
  if (!planId) return
  const request = ++reportRequest
  const days = reportDays.value
  adherenceReport.value = null
  reportLoading.value = true
  reportError.value = ''
  try {
    const { data: csv } = await getMedicationPlanAdherenceReport(planId, days)
    if (disposed || request !== reportRequest || form.id !== planId || reportDays.value !== days) return
    const stats = typeof csv === 'string' && parseReport(csv, planId)
    if (!stats) {
      reportError.value = '报表格式异常，请重试'
      return
    }
    adherenceReport.value = { csv, stats, days, planId }
  } catch {
    if (!disposed && request === reportRequest) reportError.value = '报表加载失败，请重试'
  } finally {
    if (request === reportRequest) reportLoading.value = false
  }
}

const downloadReport = () => {
  const report = adherenceReport.value
  if (!report || report.planId !== form.id || report.days !== reportDays.value || loading.value) return
  const url = URL.createObjectURL(new Blob([report.csv], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `adherence-plan-${report.planId}-${report.days}d.csv`
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}

const reloadCurrentPlan = async () => {
  await loadPlan(props.latestPlanId || form.id)
}

const addItem = () => {
  form.items.push(createEmptyItem())
}

const removeItem = (index) => {
  if (form.items.length === 1) {
    form.items[0] = createEmptyItem()
    return
  }
  form.items.splice(index, 1)
}

const buildPayload = (status) => {
  const items = form.items
    .map((item, index) => ({
      sourceSelfReportedMedicationId: item.sourceSelfReportedMedicationId || null,
      drugName: item.drugName?.trim() || '',
      drugSpec: item.drugSpec?.trim() || '',
      dosage: item.dosage?.trim() || '',
      frequencyCode: item.frequencyCode || '',
      timePoints: splitTimePoints(item.timePointsText),
      mealRelation: item.mealRelation || '',
      route: item.route?.trim() || '',
      instructions: item.instructions?.trim() || '',
      sortOrder: index
    }))
    .filter((item) => item.drugName)

  if (!form.planName?.trim()) {
    throw new Error('请先填写计划名称')
  }
  if (!items.length) {
    throw new Error('请至少录入一条药品项')
  }
  if (items.some((item) => !item.dosage || !item.frequencyCode || item.timePoints.length === 0)) {
    throw new Error('每条药品项都需要填写剂量、频次和服药时间')
  }
  validateAllTimePoints(form.items)

  return {
    patientId: props.patientId,
    planName: form.planName.trim(),
    status,
    sourceType: form.sourceType || 'MANUAL',
    effectiveFrom: null,
    effectiveTo: toIsoString(form.effectiveTo),
    notes: form.notes?.trim() || '',
    items
  }
}

const persistPlan = async (status) => {
  saving.value = true
  errorMessage.value = ''
  try {
    const payload = buildPayload(status)
    const response = form.id
      ? await updateMedicationPlan(form.id, payload)
      : await createMedicationPlan(payload)
    hydratePlan(response.data)
    emit('plan-updated', response.data)
    loadDerivedData(response.data.id)
    ElMessage.success(status === 'ACTIVE' ? '用药计划已保存并启用' : '用药计划草稿已保存')
  } catch (error) {
    errorMessage.value = error.message || '用药计划保存失败，请稍后重试'
  } finally {
    saving.value = false
  }
}

const saveDraft = async () => {
  await persistPlan('DRAFT')
}

const saveAndActivate = async () => {
  if (busy.value) return
  saving.value = true
  errorMessage.value = ''
  const patientId = props.patientId
  let savedId
  try {
    const payload = buildPayload('DRAFT')
    const response = form.id
      ? await updateMedicationPlan(form.id, payload)
      : await createMedicationPlan(payload)
    if (disposed || patientId !== props.patientId) return
    savedId = response.data.id
    hydratePlan(response.data)
    emit('plan-updated', response.data)
    loadDerivedData(response.data.id)
  } catch (error) {
    errorMessage.value = error.message || '用药计划保存失败，请稍后重试'
    return
  } finally {
    saving.value = false
  }
  if (savedId === form.id && patientId === props.patientId) await activateCurrentVersion()
}

const activateCurrentVersion = async () => {
  if (disposed || !form.id || busy.value) return
  if (savedForm !== JSON.stringify(form)) {
    errorMessage.value = '计划有未保存的修改，请先保存草稿或选择保存并启用'
    return
  }
  const check = { planId: form.id, dosageConfirmations: [] }
  pendingCheck.value = check
  errorMessage.value = ''
  for (const item of form.items) {
    if (!item.sourceSelfReportedMedicationId || item.dosage === item.sourceDosage) continue
    try {
      await ElMessageBox.confirm(
        `${item.drugName}（自报 #${item.sourceSelfReportedMedicationId}）原剂量：${item.sourceDosage || '未填写'}，计划剂量：${item.dosage}`,
        '确认剂量调整', { confirmButtonText: '确认剂量', cancelButtonText: '取消启用', type: 'warning' }
      )
    } catch {
      if (pendingCheck.value === check) clearCheck()
      return
    }
    if (pendingCheck.value !== check) return
    check.dosageConfirmations.push({
      planItemId: item.id, sourceSelfReportedMedicationId: item.sourceSelfReportedMedicationId,
      originalDosage: item.sourceDosage, targetDosage: item.dosage
    })
  }
  let alerts
  try {
    const [response, conflicts] = await Promise.all([
      getMedicationPlanDdiCheck(check.planId),
      getMedicationPlanActivationConflicts(check.planId)
    ])
    if (pendingCheck.value !== check) return
    if (!Array.isArray(conflicts.data)) throw new Error(screeningError)
    activationConflicts.value = conflicts.data
    Object.keys(firstExecutionChoices).forEach(key => delete firstExecutionChoices[key])
    conflictReason.value = ''
    alerts = response.data?.alerts
    check.expectedActivePlanId = response.data?.expectedActivePlanId ?? null
  } catch (error) {
    if (pendingCheck.value === check && error.response?.data?.code === 409) {
      clearCheck()
      errorMessage.value = error.response.data.msg
      return
    }
    // A failed request and an incomplete result both require a fresh check.
  }
  if (pendingCheck.value !== check) return
  if (!Array.isArray(alerts) || alerts.some(alert => typeof alert?.cardKey !== 'string' || !alert.cardKey.trim())) {
    clearCheck()
    errorMessage.value = screeningError
    return
  }
  pendingDdiAlerts.value = alerts
  expandedDdiAlertKey.value = ''
  if (activationConflicts.value.length) conflictDialogVisible.value = true
  else if (alerts.length) ddiDialogVisible.value = true
  else await doActivate()
}

const confirmConflictChoices = async () => {
  if (!conflictReason.value.trim() || form.items.some((item) => !firstExecutionChoices[item.id])) {
    errorMessage.value = '请为每种药选择首次执行时点并填写原因'
    return
  }
  conflictDialogVisible.value = false
  if (pendingDdiAlerts.value.length) ddiDialogVisible.value = true
  else await doActivate()
}

const doActivate = async () => {
  const acknowledgedRiskKeys = pendingDdiAlerts.value.map(alert => alert.cardKey)
  const { planId, dosageConfirmations, expectedActivePlanId } = pendingCheck.value || {}
  clearCheck()
  if (!planId || planId !== form.id || activating.value) return
  activating.value = true
  errorMessage.value = ''
  try {
    const response = await activateMedicationPlan(planId, {
      dosageConfirmations,
      expectedActivePlanId,
      acknowledgedRiskKeys,
      firstExecutionAtByItemId: activationConflicts.value.length
        ? Object.fromEntries(form.items.map(item => [item.id, toIsoString(firstExecutionChoices[item.id])]))
        : {},
      conflictReason: conflictReason.value.trim()
    })
    if (planId !== form.id) return
    hydratePlan(response.data)
    loadDerivedData(response.data.id)
    emit('plan-updated', response.data)
    ElMessage.success('当前版本已启用')
  } catch (error) {
    if (disposed || planId !== form.id) return
    const problem = error.response?.data
    if (problem?.code === 409) await loadPlan(planId)
    errorMessage.value = error.response?.data?.code === 40038 || error.message === 'MED_PLAN_DDI_SCREENING_FAILED'
      ? screeningError
      : problem?.msg || error.message || '计划启用失败，请稍后重试'
  } finally {
    activating.value = false
  }
}

const stopCurrentVersion = async () => {
  activating.value = true
  try {
    const response = await stopMedicationPlan(form.id)
    hydratePlan(response.data)
    loadDerivedData(response.data.id)
    emit('plan-updated', response.data)
  } catch (error) {
    errorMessage.value = error.message || '停用计划失败'
  } finally {
    activating.value = false
  }
}

const displayDate = (value) => {
  if (!value) return '--'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hourCycle: 'h23', timeZone: 'Asia/Shanghai' })
}

const statusText = (status) => {
  if (status === 'ACTIVE') return '已启用'
  if (status === 'DRAFT') return '草稿'
  return status || '--'
}

const taskStatusText = (status) => {
  const map = {
    PENDING: '待执行',
    COMPLETED: '已完成',
    MISSED: '已漏服',
    SKIPPED: '已跳过',
    CANCELLED: '已取消'
  }
  return map[status] || status || '--'
}

const HH_MM_RE = /^([01]\d|2[0-3]):[0-5]\d$/

const splitTimePoints = (value) =>
  (value || '')
    .replace(/，/g, ',')
    .split(',')
    .map((entry) => entry.trim())
    .filter(Boolean)

const validateAllTimePoints = (items) => {
  for (let i = 0; i < items.length; i++) {
    const item = items[i]
    if (!item.drugName?.trim()) continue
    const points = splitTimePoints(item.timePointsText)
    if (points.length === 0) {
      throw new Error(`药品项 #${i + 1}「${item.drugName}」缺少服药时间`)
    }
    for (const tp of points) {
      if (!HH_MM_RE.test(tp)) {
        throw new Error(
          `药品项 #${i + 1}「${item.drugName}」的服药时间「${tp}」格式错误，需为 HH:mm（24小时制），如 08:00、20:00`
        )
      }
    }
  }
}

const toIsoString = (value) => {
  if (!value) {
    return null
  }
  const date = new Date(`${value.replace(' ', 'T')}+08:00`)
  return Number.isNaN(date.getTime()) ? null : date.toISOString()
}

const toPickerValue = (value) => {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return ''
  }
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false
  }).format(date)
}

const taskPreviewDateFormat = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit'
})
const formatDateOnly = (date) => taskPreviewDateFormat.format(date)

watch(form, () => {
  if (pendingCheck.value) clearCheck()
}, { flush: 'sync' })

watch(
  () => props.latestPlanId,
  async (planId) => {
    if (loading.value || !planId || planId !== form.id) await loadPlan(planId)
  },
  { immediate: true }
)
</script>

<style lang="scss" scoped>
.source-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 10px;
}

.panel {
  min-width: 0;
  display: grid;
  gap: 20px;
  padding: 20px;
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-lg);
  background: var(--pro-bg-primary);
  box-shadow: var(--pro-shadow-sm);
}

.ddi-alert-list {
  max-height: min(60vh, 560px);
  overflow: auto;
  padding-right: 4px;
}

.ddi-alert-list > .ddi-alert-item {
  display: none;
}

.panel-header,
.header-actions,
.section-header,
.plan-actions,
.item-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.panel-header h3,
.section-header h4,
.summary-card strong {
  margin: 0;
  color: var(--pro-text-primary);
}

.panel-header span,
.summary-card p,
.card-label,
.item-actions span {
  margin: 0;
  color: var(--pro-text-secondary);
}

.summary-grid,
.form-grid,
.item-grid,
.item-list {
  display: grid;
  gap: 16px;
  min-width: 0;
}

.summary-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.form-grid,
.item-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.summary-card,
.item-card {
  padding: 16px;
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-md);
  background: var(--pro-bg-secondary);
}

.summary-card,
.item-card {
  display: grid;
  gap: 8px;
}

.report-section,
.report-error {
  display: grid;
  gap: 12px;
}

.report-error {
  justify-items: start;
}

.report-section p {
  margin: 0;
}

@media (max-width: 1024px) {
  .panel-header,
  .header-actions,
  .section-header,
  .plan-actions,
  .form-grid,
  .item-grid,
  .summary-grid {
    display: grid;
  }
}

.ddi-dialog-intro {
  margin: 0;
  color: var(--pro-text-secondary);
  font-size: 13px;
}

:deep(.el-dialog) {
  display: flex;
  max-height: calc(100vh - 48px);
  flex-direction: column;
  margin-top: 24px !important;
  margin-bottom: 24px;
}

:deep(.el-dialog__body) {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  display: grid;
  gap: 16px;
}

:deep(.el-dialog__footer) {
  flex: 0 0 auto;
}

.ddi-alert-list {
  display: grid;
  gap: 12px;
  max-height: 340px;
  overflow-y: auto;
}

.ddi-alert-item {
  padding: 12px;
  border-radius: 8px;
  border-left: 4px solid transparent;
}

.ddi-high {
  background: var(--pro-danger-bg);
  border-left-color: var(--pro-danger);
}

.ddi-medium {
  background: var(--pro-warning-bg);
  border-left-color: var(--pro-warning);
}

.ddi-alert-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.ddi-drug-pair {
  font-weight: 600;
  font-size: 14px;
  color: var(--pro-text-primary);
}

.ddi-message {
  margin: 0 0 4px;
  font-size: 13px;
  color: var(--pro-text-primary);
}

.ddi-action {
  margin: 0;
  font-size: 12px;
  color: var(--pro-text-secondary);
}
</style>
